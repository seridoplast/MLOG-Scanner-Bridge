package main

import (
	"crypto/tls"
	"errors"
	"net"
	"net/http"
	"os"
	"strings"
	"time"
)

func markActivity(d *Device, at time.Time) {
	prev, err := time.Parse(time.RFC3339, d.LastActivityAt)
	if err != nil || at.Truncate(time.Second).After(prev) {
		d.LastActivityAt = at.Format(time.RFC3339)
	}
}
func originalName(d Device) string {
	model := strings.TrimSpace(d.Model)
	if model == "" {
		model = "Coletor"
	}
	runes := []rune(model)
	if len(runes) > 55 {
		model = string(runes[:55])
	}
	id := d.ID
	if len(id) > 4 {
		id = id[len(id)-4:]
	}
	return model + " · " + id
}
func (s *Server) resetNames(w http.ResponseWriter, r *http.Request) {
	if !s.admin(w, r) {
		return
	}
	if r.Method != "POST" {
		fail(w, 405, "metodo")
		return
	}
	var in struct {
		ID  string `json:"id"`
		All bool   `json:"all"`
	}
	if !readJSON(w, r, &in) {
		return
	}
	if (in.All && in.ID != "") || (!in.All && !validDeviceID(in.ID)) {
		fail(w, 400, "selecione um coletor ou todos")
		return
	}
	s.Lock()
	defer s.Unlock()
	if !in.All {
		if _, ok := s.devices[in.ID]; !ok {
			fail(w, 404, "coletor não cadastrado")
			return
		}
	}
	count := 0
	old := map[string]Device{}
	persisted := map[string]Device{}
	for id, d := range s.devices {
		if !in.All && id != in.ID {
			continue
		}
		old[id] = d
		persisted[id] = s.db.Devices[id]
		d.Name = originalName(d)
		d.NamePending = true
		d.ResetNamePending = true
		s.devices[id] = d
		s.db.Devices[id] = d
		count++
	}
	if err := s.save(); err != nil {
		for id, d := range old {
			s.devices[id] = d
			s.db.Devices[id] = persisted[id]
		}
		fail(w, 500, err.Error())
		return
	}
	reply(w, 200, map[string]int{"reset": count})
}

func (s *Server) startWebAdmin(addr, cert, key string) error {
	password := os.Getenv("SERIDOPLAST_WEB_PASSWORD")
	if len(password) < 8 || len(password) > 256 || cert == "" || key == "" {
		return errors.New("modo web remoto requer SERIDOPLAST_WEB_PASSWORD (8 a 256 caracteres), certificado e chave TLS")
	}
	pair, err := tls.LoadX509KeyPair(cert, key)
	if err != nil {
		return err
	}
	ln, err := net.Listen("tcp", addr)
	if err != nil {
		return err
	}
	setDiagnosticFingerprint(pair.Certificate[0])
	srv := &http.Server{Handler: resilientHTTP(s.webAdminHandler(password)), ReadHeaderTimeout: 5 * time.Second, IdleTimeout: 15 * time.Second, TLSConfig: &tls.Config{MinVersion: tls.VersionTLS12, Certificates: []tls.Certificate{pair}}}
	go func() {
		if err := srv.ServeTLS(ln, "", ""); err != nil && err != http.ErrServerClosed {
			panic(err)
		}
	}()
	return nil
}

// A conexão é distinta de atividade; falta de telemetria nunca vira ociosidade.
func activityState(d Device, now time.Time) string {
	if !d.Online {
		return "offline"
	}
	if d.RecentActivity {
		return "active"
	}
	at, err := time.Parse(time.RFC3339, d.LastActivityAt)
	if err == nil && !at.After(now) && now.Sub(at) < 2*time.Minute {
		return "active"
	}
	if !d.Accessibility || err != nil || at.After(now) {
		return "unknown"
	}
	if now.Sub(at) >= 20*time.Minute {
		return "idle"
	}
	return "online"
}
