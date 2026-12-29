package main

import (
	"archive/zip"
	"bytes"
	"net/http/httptest"
	"os"
	"path/filepath"
	"strings"
	"testing"
)

func diagnosticFixture(t *testing.T, text string, invalid bool) []byte {
	var b bytes.Buffer
	z := zip.NewWriter(&b)
	for name, value := range map[string]string{"resumo.txt": text, "estado.log": "test"} {
		f, e := z.Create(name)
		if e != nil {
			t.Fatal(e)
		}
		if _, e = f.Write([]byte(value)); e != nil {
			t.Fatal(e)
		}
	}
	if invalid {
		f, _ := z.Create("../outside")
		f.Write([]byte("bad"))
	}
	if e := z.Close(); e != nil {
		t.Fatal(e)
	}
	return b.Bytes()
}
func TestDiagnosticUploadAndPrivacy(t *testing.T) {
	s, e := newServer(filepath.Join(t.TempDir(), "dados.json"), 8765)
	if e != nil {
		t.Fatal(e)
	}
	id := strings.Repeat("a", 32)
	s.devices[id] = Device{ID: id, Name: "Teste"}
	h := s.webAdminHandler("test@123")
	upload := func(token string, data []byte, origin string) *httptest.ResponseRecorder {
		r := httptest.NewRequest("POST", "https://central.local/api/device/diagnostics?id="+id, bytes.NewReader(data))
		r.Header.Set("Content-Type", "application/zip")
		r.Header.Set("X-Bridge-Token", token)
		if origin != "" {
			r.Header.Set("Origin", origin)
		}
		w := httptest.NewRecorder()
		h.ServeHTTP(w, r)
		return w
	}
	first := diagnosticFixture(t, "one", false)
	second := diagnosticFixture(t, "two", false)
	if w := upload("bad", first, ""); w.Code != 401 {
		t.Fatal(w.Code)
	}
	if w := upload(s.db.Token, first, "https://central.local"); w.Code != 403 {
		t.Fatal(w.Code)
	}
	if w := upload(s.db.Token, first, ""); w.Code != 200 {
		t.Fatal(w.Code, w.Body.String())
	}
	if w := upload(s.db.Token, diagnosticFixture(t, "evil", true), ""); w.Code != 400 {
		t.Fatal(w.Code)
	}
	path := filepath.Join(s.diagnosticDir(), id+".zip")
	b, _ := os.ReadFile(path)
	if !bytes.Equal(b, first) {
		t.Fatal("invalid upload overwrote report")
	}
	if w := upload(s.db.Token, second, ""); w.Code != 200 {
		t.Fatal(w.Code)
	}
	b, _ = os.ReadFile(path)
	if !bytes.Equal(b, second) {
		t.Fatal("latest not replaced")
	}
	for _, p := range []string{"/api/admin/diagnostics", "/api/admin/diagnostics?id=" + id} {
		r := httptest.NewRequest("GET", "https://central.local"+p, nil)
		w := httptest.NewRecorder()
		h.ServeHTTP(w, r)
		if w.Code != 401 {
			t.Fatal("public access", w.Code)
		}
	}
	r := httptest.NewRequest("GET", "/api/admin/diagnostics?id="+id, nil)
	r.RemoteAddr = "127.0.0.1:12345"
	w := httptest.NewRecorder()
	s.handle(w, r)
	if w.Code != 200 || !bytes.Equal(w.Body.Bytes(), second) {
		t.Fatal("download", w.Code)
	}
}
