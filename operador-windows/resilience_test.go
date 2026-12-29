package main

import (
	"bytes"
	"fmt"
	"io"
	"net"
	"net/http"
	"net/http/httptest"
	"path/filepath"
	"strings"
	"testing"
	"time"
)

func TestSlowRoleBodyDoesNotBlockCentral(t *testing.T) {
	s, err := newServer(filepath.Join(t.TempDir(), "dados.json"), 8765)
	if err != nil {
		t.Fatal(err)
	}
	ts := httptest.NewServer(resilientHTTP(http.HandlerFunc(s.handle)))
	defer ts.Close()
	conn, err := net.Dial("tcp", strings.TrimPrefix(ts.URL, "http://"))
	if err != nil {
		t.Fatal(err)
	}
	defer conn.Close()
	fmt.Fprintf(conn, "POST /api/admin/roles HTTP/1.1\r\nHost: localhost\r\nContent-Type: application/json\r\nContent-Length: 150\r\n\r\n{")
	// Leave the incomplete request open while checking the real state endpoint.
	time.Sleep(50 * time.Millisecond)
	c := &http.Client{Timeout: time.Second}
	r, err := c.Get(ts.URL + "/api/admin/state")
	if err != nil {
		t.Fatal(err)
	}
	defer r.Body.Close()
	if r.StatusCode != 200 {
		t.Fatal(r.Status)
	}
	if !r.Close {
		t.Fatal("stale HTTP connection could be reused")
	}
	conn.Close()
}
func TestHealthIndependentOfDBLock(t *testing.T) {
	s, err := newServer(filepath.Join(t.TempDir(), "dados.json"), 8765)
	if err != nil {
		t.Fatal(err)
	}
	ts := httptest.NewServer(resilientHTTP(http.HandlerFunc(s.handle)))
	defer ts.Close()
	c := &http.Client{Timeout: time.Second}
	check := func(want string) {
		r, err := c.Get(ts.URL + "/api/admin/health")
		if err != nil {
			t.Fatal(err)
		}
		defer r.Body.Close()
		b, _ := io.ReadAll(r.Body)
		if r.StatusCode != 200 || !bytes.Contains(b, []byte(want)) {
			t.Fatalf("%d %s", r.StatusCode, b)
		}
	}
	s.Lock()
	check(`"ready":false`)
	s.Unlock()
	check(`"ready":true`)
}
