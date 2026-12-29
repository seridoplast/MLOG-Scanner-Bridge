package main

import (
	"bytes"
	"log"
	"net/http"
	"strings"
	"sync/atomic"
	"time"
)

// Interface enumeration must never hold the DB mutex or block a request.
var ipSnapshot atomic.Value

func cachedLocalIPs() []string {
	if v := ipSnapshot.Load(); v != nil {
		return v.([]string)
	}
	return []string{}
}
func refreshLocalIPs() {
	for {
		ipSnapshot.Store(localIPs())
		time.Sleep(15 * time.Second)
	}
}

// Unauthenticated collector ping remains unchanged; admin health has the same
// access checks as all admin endpoints. TryLock does not queue behind a stuck request.
func (s *Server) health(w http.ResponseWriter, r *http.Request) {
	if !s.admin(w, r) {
		return
	}
	if r.Method != http.MethodGet {
		fail(w, 405, "metodo")
		return
	}
	ready := s.TryLock()
	if ready {
		s.Unlock()
	}
	reply(w, 200, map[string]interface{}{"ok": true, "ready": ready, "version": centralVersion})
}

// JSON replies are buffered so a slow/abandoned client cannot keep the DB
// locked while the response is sent. Binary transfers retain streaming.
type bufferedReply struct {
	headers http.Header
	status  int
	body    bytes.Buffer
}

func (b *bufferedReply) Header() http.Header { return b.headers }
func (b *bufferedReply) WriteHeader(n int) {
	if b.status == 0 {
		b.status = n
	}
}
func (b *bufferedReply) Write(p []byte) (int, error) {
	if b.status == 0 {
		b.status = 200
	}
	return b.body.Write(p)
}
func resilientHTTP(next http.Handler) http.Handler {
	return http.HandlerFunc(func(w http.ResponseWriter, r *http.Request) {
		path := r.URL.Path
		if !strings.HasPrefix(path, "/api/") {
			next.ServeHTTP(w, r)
			return
		}
		rc := http.NewResponseController(w)
		if path == "/api/device/apk" || path == "/api/admin/apk/upload" || path == "/api/admin/export-roles" || path == "/api/device/diagnostics" || path == "/api/admin/diagnostics" && r.URL.Query().Get("id") != "" {
			_ = rc.SetReadDeadline(time.Now().Add(5 * time.Minute))
			_ = rc.SetWriteDeadline(time.Now().Add(5 * time.Minute))
			next.ServeHTTP(w, r)
			return
		}
		_ = rc.SetReadDeadline(time.Now().Add(8 * time.Second))
		started := time.Now()
		b := &bufferedReply{headers: make(http.Header)}
		next.ServeHTTP(b, r)
		if elapsed := time.Since(started); elapsed > 2*time.Second {
			log.Printf("API lenta %s %s: %s (HTTP %d)", r.Method, path, elapsed, b.status)
		}
		if r.Context().Err() != nil {
			return
		}
		for k, v := range b.headers {
			w.Header()[k] = v
		}
		// Avoid reusing stale HTTP/1 sockets after Wi-Fi changes or sleep.
		if r.ProtoMajor == 1 {
			w.Header().Set("Connection", "close")
		}
		_ = rc.SetWriteDeadline(time.Now().Add(8 * time.Second))
		if b.status == 0 {
			b.status = 200
		}
		w.WriteHeader(b.status)
		_, _ = w.Write(b.body.Bytes())
	})
}
