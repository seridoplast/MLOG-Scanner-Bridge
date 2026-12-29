package main

import (
	"net/http"
	"net/http/httptest"
	"path/filepath"
	"strings"
	"testing"
	"time"
)

func TestWebLogin411(t *testing.T) {
	s, e := newServer(filepath.Join(t.TempDir(), "dados.json"), 8765)
	if e != nil {
		t.Fatal(e)
	}
	h := s.webAdminHandler("test@123")
	request := func(method, path, body, origin string, c *http.Cookie) *httptest.ResponseRecorder {
		r := httptest.NewRequest(method, "https://central.local"+path, strings.NewReader(body))
		r.RemoteAddr = "192.168.0.5:1234"
		if method == "POST" {
			r.Header.Set("Content-Type", "application/x-www-form-urlencoded")
		}
		if origin != "" {
			r.Header.Set("Origin", origin)
		}
		if c != nil {
			r.AddCookie(c)
		}
		w := httptest.NewRecorder()
		h.ServeHTTP(w, r)
		return w
	}
	o := "https://central.local"
	w := request("GET", "/?ranking=1", "", "", nil)
	if w.Code != 200 || !strings.Contains(w.Body.String(), "/api/ranking/live") || w.Header().Get("WWW-Authenticate") != "" {
		t.Fatal(w.Code, w.Header())
	}
	w = request("GET", "/login?ranking=1", "", "", nil)
	if w.Code != 303 || w.Header().Get("Location") != "/?ranking=1" {
		t.Fatal(w.Code, w.Body.String())
	}
	w = request("POST", "/login", "password=test%40123", "https://evil.local", nil)
	if w.Code != 403 {
		t.Fatal(w.Code)
	}
	w = request("POST", "/login?ranking=1", "password=test%40123", o, nil)
	if w.Code != 303 || w.Header().Get("Location") != "/?ranking=1" {
		t.Fatal(w.Code, w.Header())
	}
	c := w.Result().Cookies()[0]
	if !c.Secure || !c.HttpOnly || c.SameSite != http.SameSiteStrictMode || c.MaxAge != 2592000 {
		t.Fatal(c)
	}
	for _, path := range []string{"/", "/?ranking=1", "/api/admin/state"} {
		w = request("GET", path, "", "", c)
		if w.Code != 200 {
			t.Fatal(path, w.Code)
		}
	}
	w = request("GET", "/api/device/heartbeat", "", "", c)
	if w.Code != 404 {
		t.Fatal(w.Code)
	}
	w = request("POST", "/logout", "", o, c)
	if w.Code != 303 {
		t.Fatal(w.Code)
	}
	w = request("GET", "/api/admin/state", "", "", c)
	if w.Code != 401 {
		t.Fatal(w.Code)
	}
	for i := 0; i < 5; i++ {
		w = request("POST", "/login", "password=wrong", o, nil)
		if w.Code != 401 {
			t.Fatal(i, w.Code)
		}
	}
	w = request("POST", "/login", "password=test%40123", o, nil)
	if w.Code != 429 {
		t.Fatal(w.Code)
	}
}
func TestWebSessionExpiry411(t *testing.T) {
	a := newWebSessions()
	now := time.Now()
	token, status := a.login("1", true, now)
	if status != 200 || !a.valid(token, now) || a.valid(token, now.Add(webSessionTTL)) {
		t.Fatal("session expiry")
	}
	for i := 0; i < 5; i++ {
		a.login("2", false, now)
	}
	if _, status := a.login("2", true, now); status != 429 {
		t.Fatal(status)
	}
	if _, status := a.login("2", true, now.Add(webAttemptWindow)); status != 200 {
		t.Fatal(status)
	}
}
