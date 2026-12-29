package main

import (
	"archive/zip"
	"crypto/sha256"
	"encoding/hex"
	"io"
	"net/http"
	"os"
	"path/filepath"
	"sort"
	"sync"
	"sync/atomic"
	"time"
)

const maxDiagnosticZIP = 80 << 20

var diagnosticFingerprint atomic.Value
var diagnosticFiles sync.Mutex
var diagnosticSlots = make(chan struct{}, 2)

func setDiagnosticFingerprint(der []byte) {
	hash := sha256.Sum256(der)
	diagnosticFingerprint.Store(hex.EncodeToString(hash[:]))
}
func (s *Server) diagnosticDir() string { return filepath.Join(filepath.Dir(s.path), "diagnosticos") }
func validDiagnosticZIP(path string) bool {
	z, err := zip.OpenReader(path)
	if err != nil {
		return false
	}
	defer z.Close()
	limits := map[string]uint64{"resumo.txt": 65536, "tela.mp4": 65 << 20, "bridge.log": 4 << 20, "estado.log": 1 << 20}
	seen := map[string]bool{}
	for _, f := range z.File {
		limit, ok := limits[f.Name]
		if !ok || seen[f.Name] || f.FileInfo().IsDir() || f.UncompressedSize64 > limit {
			return false
		}
		seen[f.Name] = true
		// Verify CRC and bound decompression; never extract into the server tree.
		r, err := f.Open()
		if err != nil {
			return false
		}
		n, err := io.Copy(io.Discard, io.LimitReader(r, int64(limit)+1))
		r.Close()
		if err != nil || n > int64(limit) || uint64(n) != f.UncompressedSize64 {
			return false
		}
	}
	return seen["resumo.txt"] && (seen["tela.mp4"] || seen["bridge.log"] || seen["estado.log"])
}
func (s *Server) diagnosticUpload(w http.ResponseWriter, r *http.Request) {
	if r.Method != http.MethodPost {
		fail(w, 405, "metodo")
		return
	}
	if r.TLS == nil || r.Header.Get("Origin") != "" {
		fail(w, 403, "envio apenas pelo coletor via HTTPS")
		return
	}
	if !s.authorized(w, r) {
		return
	}
	id := r.URL.Query().Get("id")
	if !validDeviceID(id) {
		fail(w, 400, "coletor invalido")
		return
	}
	s.Lock()
	_, known := s.devices[id]
	s.Unlock()
	if !known {
		fail(w, 404, "coletor desconhecido")
		return
	}
	if r.Header.Get("Content-Type") != "application/zip" || r.ContentLength <= 0 || r.ContentLength > maxDiagnosticZIP {
		fail(w, 413, "ZIP invalido ou grande demais")
		return
	}
	select {
	case diagnosticSlots <- struct{}{}:
		defer func() { <-diagnosticSlots }()
	default:
		fail(w, 503, "outro diagnostico em envio")
		return
	}
	dir := s.diagnosticDir()
	if err := os.MkdirAll(dir, 0700); err != nil {
		fail(w, 500, "pasta indisponivel")
		return
	}
	f, err := os.CreateTemp(dir, "upload-*.tmp")
	if err != nil {
		fail(w, 500, "arquivo indisponivel")
		return
	}
	temp := f.Name()
	defer os.Remove(temp)
	n, err := io.Copy(f, http.MaxBytesReader(w, r.Body, maxDiagnosticZIP))
	if err == nil {
		err = f.Sync()
	}
	closeErr := f.Close()
	if err != nil || closeErr != nil || n != r.ContentLength || !validDiagnosticZIP(temp) {
		fail(w, 400, "ZIP incompleto ou formato invalido")
		return
	}
	diagnosticFiles.Lock()
	err = os.Rename(temp, filepath.Join(dir, id+".zip"))
	diagnosticFiles.Unlock()
	if err != nil {
		fail(w, 500, "nao foi possivel substituir diagnostico")
		return
	}
	reply(w, 200, map[string]bool{"ok": true})
}

type diagnosticRow struct {
	ID   string    `json:"id"`
	Name string    `json:"name"`
	At   time.Time `json:"at"`
	Size int64     `json:"size"`
}

func (s *Server) diagnosticsAdmin(w http.ResponseWriter, r *http.Request) {
	if !s.admin(w, r) {
		return
	}
	if r.Method != http.MethodGet {
		fail(w, 405, "metodo")
		return
	}
	if id := r.URL.Query().Get("id"); id != "" {
		if !validDeviceID(id) {
			fail(w, 400, "coletor invalido")
			return
		}
		diagnosticFiles.Lock()
		f, err := os.Open(filepath.Join(s.diagnosticDir(), id+".zip"))
		diagnosticFiles.Unlock()
		if err != nil {
			fail(w, 404, "diagnostico nao encontrado")
			return
		}
		defer f.Close()
		info, err := f.Stat()
		if err != nil {
			fail(w, 500, "arquivo indisponivel")
			return
		}
		w.Header().Set("Content-Type", "application/zip")
		w.Header().Set("Content-Disposition", `attachment; filename="diagnostico-`+id+`.zip"`)
		w.Header().Set("Cache-Control", "no-store")
		http.ServeContent(w, r, id+".zip", info.ModTime(), f)
		return
	}
	entries, err := os.ReadDir(s.diagnosticDir())
	if err != nil && !os.IsNotExist(err) {
		fail(w, 500, "pasta indisponivel")
		return
	}
	rows := []diagnosticRow{}
	s.Lock()
	names := map[string]string{}
	for id, d := range s.devices {
		names[id] = d.Name
	}
	s.Unlock()
	for _, e := range entries {
		name := e.Name()
		if len(name) != 36 || name[32:] != ".zip" || !validDeviceID(name[:32]) || e.IsDir() {
			continue
		}
		info, err := e.Info()
		if err != nil {
			continue
		}
		id := name[:32]
		label := names[id]
		if label == "" {
			label = "Coletor " + id[:8]
		}
		rows = append(rows, diagnosticRow{id, label, info.ModTime(), info.Size()})
	}
	sort.Slice(rows, func(i, j int) bool { return rows[i].At.After(rows[j].At) })
	pin, _ := diagnosticFingerprint.Load().(string)
	reply(w, 200, map[string]interface{}{"rows": rows, "fingerprint": pin})
}
