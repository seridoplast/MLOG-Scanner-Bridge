package main

import (
	"encoding/json"
	"fmt"
	"log"
	"os"
	"path/filepath"
	"runtime"
	"strings"
	"time"
)

func monthNamePT(m time.Month) string {
	names := []string{"", "janeiro", "fevereiro", "março", "abril", "maio", "junho", "julho", "agosto", "setembro", "outubro", "novembro", "dezembro"}
	if int(m) >= 0 && int(m) < len(names) {
		return names[int(m)]
	}
	return fmt.Sprintf("%02d", int(m))
}
func (s *Server) archiveDayDir(t time.Time) string {
	tt := t.In(time.FixedZone("BRT", -3*3600))
	return filepath.Join(filepath.Dir(s.path), "historico", strings.ToLower(monthNamePT(tt.Month())), fmt.Sprintf("%02d", tt.Year()%100))
}
func (s *Server) archiveSnapshotBestEffort() {
	dir := s.archiveDayDir(time.Now())
	if err := os.MkdirAll(dir, 0755); err != nil {
		return
	}
	payload := struct {
		SavedAt string `json:"savedAt"`
		Version string `json:"version"`
		Data    DB     `json:"data"`
	}{SavedAt: time.Now().Format(time.RFC3339), Version: centralVersion, Data: s.db}
	raw, err := json.MarshalIndent(payload, "", "  ")
	if err != nil {
		return
	}
	tmp := filepath.Join(dir, time.Now().In(productivityZone).Format("2006-01-02")+"-central.json.tmp")
	final := filepath.Join(dir, time.Now().In(productivityZone).Format("2006-01-02")+"-central.json")
	if err := os.WriteFile(tmp, raw, 0644); err != nil {
		return
	}
	if runtime.GOOS == "windows" {
		backup := final + ".bak"
		_ = os.Remove(backup)
		if _, err := os.Stat(final); err == nil {
			if err = os.Rename(final, backup); err != nil {
				log.Printf("Falha no backup: %v", err)
				return
			}
		}
		if err := os.Rename(tmp, final); err != nil {
			_ = os.Rename(backup, final)
			log.Printf("Falha no backup: %v", err)
			return
		}
		_ = os.Remove(backup)
		return
	}
	if err := os.Rename(tmp, final); err != nil {
		log.Printf("Falha no backup: %v", err)
	}
}
func (s *Server) archiveProductivityBestEffort(events []ProductivityEvent) {
	if len(events) == 0 {
		return
	}
	now := time.Now()
	dir := s.archiveDayDir(now)
	if err := os.MkdirAll(dir, 0755); err != nil {
		return
	}
	path := filepath.Join(dir, now.In(productivityZone).Format("2006-01-02")+"-produtividade.jsonl")
	line, err := json.Marshal(productivityBatch{Events: events})
	if err != nil {
		return
	}
	line = append(line, byte('\n'))
	f, err := os.OpenFile(path, os.O_CREATE|os.O_WRONLY|os.O_APPEND, 0644)
	if err != nil {
		return
	}
	defer f.Close()
	_, _ = f.Write(line)
	_ = f.Sync()
}
