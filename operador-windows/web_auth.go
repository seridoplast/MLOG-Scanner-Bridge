package main

import (
	"context"
	"crypto/rand"
	"crypto/sha256"
	"crypto/subtle"
	"encoding/base64"
	"html/template"
	"net"
	"net/http"
	"strings"
	"sync"
	"time"
)

// Remote authentication is independent of collector authentication and localhost.
type webAdminKey struct{}

const webCookie = "central_session_v411"
const webSessionTTL = 30 * 24 * time.Hour
const webAttemptWindow = 5 * time.Minute

type loginAttempt struct {
	count int
	until time.Time
}
type webSessions struct {
	mu       sync.Mutex
	sessions map[[32]byte]time.Time
	attempts map[string]loginAttempt
	global   loginAttempt
}

func newWebSessions() *webSessions {
	return &webSessions{sessions: make(map[[32]byte]time.Time), attempts: make(map[string]loginAttempt)}
}
func (a *webSessions) prune(now time.Time) {
	for k, v := range a.sessions {
		if !now.Before(v) {
			delete(a.sessions, k)
		}
	}
	for k, v := range a.attempts {
		if !now.Before(v.until) {
			delete(a.attempts, k)
		}
	}
	if !now.Before(a.global.until) {
		a.global = loginAttempt{}
	}
}
func (a *webSessions) login(ip string, correct bool, now time.Time) (string, int) {
	a.mu.Lock()
	defer a.mu.Unlock()
	a.prune(now)
	v := a.attempts[ip]
	if v.count >= 5 || a.global.count >= 100 || (len(a.attempts) >= 4096 && v.count == 0) {
		return "", http.StatusTooManyRequests
	}
	if !correct {
		if v.count == 0 {
			v.until = now.Add(webAttemptWindow)
		}
		v.count++
		a.attempts[ip] = v
		if a.global.count == 0 {
			a.global.until = now.Add(webAttemptWindow)
		}
		a.global.count++
		return "", http.StatusUnauthorized
	}
	delete(a.attempts, ip)
	if len(a.sessions) >= 4096 {
		return "", http.StatusServiceUnavailable
	}
	var random [32]byte
	if _, err := rand.Read(random[:]); err != nil {
		return "", http.StatusServiceUnavailable
	}
	token := base64.RawURLEncoding.EncodeToString(random[:])
	a.sessions[sha256.Sum256([]byte(token))] = now.Add(webSessionTTL)
	return token, http.StatusOK
}
func (a *webSessions) valid(token string, now time.Time) bool {
	if len(token) != 43 {
		return false
	}
	a.mu.Lock()
	defer a.mu.Unlock()
	return now.Before(a.sessions[sha256.Sum256([]byte(token))])
}
func (a *webSessions) revoke(token string) {
	a.mu.Lock()
	defer a.mu.Unlock()
	delete(a.sessions, sha256.Sum256([]byte(token)))
}
func sessionCookie(token string, expires time.Time, maxAge int) *http.Cookie {
	return &http.Cookie{Name: webCookie, Value: token, Path: "/", Secure: true, HttpOnly: true, SameSite: http.SameSiteStrictMode, Expires: expires, MaxAge: maxAge}
}
func rankingDestination(r *http.Request) string {
	if r.URL.Query().Get("ranking") == "1" {
		return "/?ranking=1"
	}
	return "/"
}
func loginDestination(r *http.Request) string {
	if rankingDestination(r) != "/" {
		return "/login?ranking=1"
	}
	return "/login"
}

var loginPage = template.Must(template.ParseFS(webFiles, "web/login.html"))

func showLogin(w http.ResponseWriter, r *http.Request, status int, message string) {
	w.Header().Set("Content-Type", "text/html; charset=utf-8")
	w.WriteHeader(status)
	_ = loginPage.ExecuteTemplate(w, "login.html", struct{ Action, Message string }{loginDestination(r), message})
}
func (s *Server) webAdminHandler(password string) http.Handler {
	ph := sha256.Sum256([]byte(password))
	sessions := newWebSessions()
	return http.HandlerFunc(func(w http.ResponseWriter, r *http.Request) {
		w.Header().Set("Cache-Control", "no-store")
		w.Header().Set("X-Content-Type-Options", "nosniff")
		w.Header().Set("X-Frame-Options", "DENY")
		w.Header().Set("Referrer-Policy", "same-origin")
		if r.TLS == nil {
			http.Error(w, "HTTPS obrigatório", 403)
			return
		}
		if r.URL.Path == "/api/device/apk/enroll" || r.URL.Path == "/api/device/apk/catalog" || r.URL.Path == "/api/device/apk/select" || r.URL.Path == "/api/device/apk" || r.URL.Path == "/api/device/apk/status" {
            if r.Header.Get("Origin") != "" || !privateCollectorPeer(r) {
                fail(w, 403, "Atualizações apenas na rede local"); return
            }
            s.handle(w,r)
            return
        }
        if r.URL.Path == "/api/device/diagnostics" {
			s.diagnosticUpload(w, r)
			return
		}
		origin := r.Header.Get("Origin")
		safe := r.Method == "GET" || r.Method == "HEAD"
		if (!safe && origin != "https://"+r.Host) || (origin != "" && origin != "https://"+r.Host) {
			http.Error(w, "Origem recusada", 403)
			return
		}
		path := r.URL.Path
		// Public TV routes are exact and read-only. No admin context is granted.
		if path == "/" && r.URL.Query().Get("ranking") == "1" && safe {
			b, err := webFiles.ReadFile("web/ranking-public.html")
			if err != nil {
				http.Error(w, "Ranking indisponivel", 500)
				return
			}
			w.Header().Set("Content-Type", "text/html; charset=utf-8")
			_, _ = w.Write(b)
			return
		}
		if path == "/api/ranking/live" {
			s.publicRanking(w, r)
			return
		}
		if path == "/login" && safe && r.URL.Query().Get("ranking") == "1" {
			http.Redirect(w, r, "/?ranking=1", http.StatusSeeOther)
			return
		}
		if safe && (path == "/assets/seridoplast-h1.png" || path == "/assets/app-icon.png") {
			name := "web/seridoplast-h1.png"
			if path == "/assets/app-icon.png" {
				name = "web/favicon.png"
			}
			b, err := webFiles.ReadFile(name)
			if err != nil {
				http.NotFound(w, r)
				return
			}
			w.Header().Set("Content-Type", "image/png")
			_, _ = w.Write(b)
			return
		}
		var token string
		if c, err := r.Cookie(webCookie); err == nil {
			token = c.Value
		}
		now := time.Now()
		valid := sessions.valid(token, now)
		if path == "/assets/login-logo.png" && safe {
			b, err := webFiles.ReadFile("web/seridoplast-h1.png")
			if err != nil {
				http.NotFound(w, r)
				return
			}
			w.Header().Set("Content-Type", "image/png")
			_, _ = w.Write(b)
			return
		}
		if path == "/login" {
			if safe {
				if valid {
					http.Redirect(w, r, rankingDestination(r), http.StatusSeeOther)
					return
				}
				showLogin(w, r, 200, "")
				return
			}
			if r.Method != "POST" {
				http.Error(w, "Método inválido", 405)
				return
			}
			r.Body = http.MaxBytesReader(w, r.Body, 4096)
			if err := r.ParseForm(); err != nil {
				showLogin(w, r, 400, "Solicitação inválida.")
				return
			}
			p := r.PostForm.Get("password")
			h := sha256.Sum256([]byte(p))
			ip, _, _ := net.SplitHostPort(r.RemoteAddr)
			newToken, status := sessions.login(ip, len(p) <= 256 && subtle.ConstantTimeCompare(h[:], ph[:]) == 1, now)
			if status != 200 {
				msg := "Senha incorreta. Tente novamente."
				if status == 429 {
					msg = "Muitas tentativas. Aguarde até 5 minutos."
					w.Header().Set("Retry-After", "300")
				} else if status == 503 {
					msg = "Não foi possível iniciar a sessão. Tente novamente."
				}
				showLogin(w, r, status, msg)
				return
			}
			if valid {
				sessions.revoke(token)
			}
			http.SetCookie(w, sessionCookie(newToken, now.Add(webSessionTTL), int(webSessionTTL/time.Second)))
			http.Redirect(w, r, rankingDestination(r), http.StatusSeeOther)
			return
		}
		if path == "/logout" {
			if r.Method != "POST" {
				http.Error(w, "Método inválido", 405)
				return
			}
			sessions.revoke(token)
			http.SetCookie(w, sessionCookie("", time.Unix(1, 0), -1))
			http.Redirect(w, r, "/login", http.StatusSeeOther)
			return
		}
		if path != "/" && !strings.HasPrefix(path, "/assets/") && !strings.HasPrefix(path, "/api/admin/") {
			http.NotFound(w, r)
			return
		}
		if !valid {
			if path == "/" && safe {
				http.Redirect(w, r, loginDestination(r), http.StatusSeeOther)
				return
			}
			fail(w, 401, "Sessão expirada. Entre novamente.")
			return
		}
		s.handle(w, r.WithContext(context.WithValue(r.Context(), webAdminKey{}, true)))
	})
}
