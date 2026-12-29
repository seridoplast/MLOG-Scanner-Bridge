package main

import (
	"net/http"
	"path/filepath"
	"time"
)

// Overlay: the original event journal and backups are never rewritten.
// Corrections are applied consistently to live reports and archived exports.
type RoleCorrection struct {
	ID       string `json:"id"`
	DeviceID string `json:"deviceId"`
	Name     string `json:"name"`
	Start    int64  `json:"start"`
	End      int64  `json:"end"`
	From     string `json:"from"`
	To       string `json:"to"`
	At       int64  `json:"at"`
}

func (s *Server) roleCorrections(w http.ResponseWriter, r *http.Request) {
	if !s.admin(w, r) {
		return
	}
	if r.Method == "GET" {
		s.Lock()
		out := append([]RoleCorrection{}, s.db.RoleCorrections...)
		s.Unlock()
		reply(w, 200, out)
		return
	}
	if r.Method != "POST" {
		fail(w, 405, "metodo")
		return
	}
	var in struct {
		DeviceID string `json:"deviceId"`
		Start    string `json:"start"`
		End      string `json:"end"`
		From     string `json:"from"`
		To       string `json:"to"`
		Confirm  bool   `json:"confirm"`
		Undo     string `json:"undo"`
	}
	if !readJSON(w, r, &in) {
		return
	}
	if in.Undo != "" {
		s.Lock()
		defer s.Unlock()
		old := s.db.RoleCorrections
		if !in.Confirm || len(old) == 0 || old[len(old)-1].ID != in.Undo {
			fail(w, 409, "Somente a última correção pode ser desfeita")
			return
		}
		s.db.RoleCorrections = append([]RoleCorrection(nil), old[:len(old)-1]...)
		if err := s.save(); err != nil {
			s.db.RoleCorrections = old
			fail(w, 500, "Falha ao desfazer")
			return
		}
		reply(w, 200, map[string]bool{"ok": true})
		return
	}
	start, e := time.ParseInLocation("2006-01-02", in.Start, productivityZone)
	end, e2 := time.ParseInLocation("2006-01-02", in.End, productivityZone)
	if e != nil || e2 != nil || end.Before(start) || start.After(time.Now()) || end.After(start.AddDate(5, 0, 0)) || !((in.From == "checker" && in.To == "separator") || (in.From == "separator" && in.To == "checker") || (in.From == "unassigned" && (in.To == "separator" || in.To == "checker"))) {
		fail(w, 400, "Intervalo ou funções inválidas")
		return
	}
	end = end.AddDate(0, 0, 1)
	now := time.Now()
	if end.After(now) {
		end = now
	}
	s.Lock()
	if _, ok := s.devices[in.DeviceID]; !ok {
		s.Unlock()
		fail(w, 404, "Coletor inexistente")
		return
	}
	c := RoleCorrection{ID: uid(), DeviceID: in.DeviceID, Name: s.collectorName(in.DeviceID), Start: start.UnixMilli(), End: end.UnixMilli(), From: in.From, To: in.To, At: now.UnixMilli()}
	t := &Server{db: DB{RoleHistory: copyRoles(s.db.RoleHistory), RoleCorrections: append([]RoleCorrection(nil), s.db.RoleCorrections...), RankingParticipants: copyFlags(s.db.RankingParticipants), RankingBlacklist: copyFlags(s.db.RankingBlacklist)}, devices: map[string]Device{}, productivity: append([]ProductivityEvent(nil), s.productivity...)}
	for k, v := range s.devices {
		t.devices[k] = v
	}
	deleted := map[string]int64{}
	for k, v := range s.db.DeletedCollectorBefore {
		deleted[k] = v
	}
	journal := s.productivityPath()
	root := filepath.Join(filepath.Dir(s.path), "historico")
	s.Unlock()
	if err := t.addArchiveForExport(root, journal, deleted, start, end); err != nil {
		fail(w, 500, "Falha ao ler histórico: "+err.Error())
		return
	}
	count := 0
	for _, e := range t.productivity {
		if e.DeviceID == c.DeviceID && e.At >= c.Start && e.At < c.End {
			role, _, _ := t.eventRole(e)
			if role == c.From {
				count++
			}
		}
	}
	if !in.Confirm {
		reply(w, 200, map[string]int{"events": count})
		return
	}
	s.Lock()
	defer s.Unlock()
	// No event is erased, including data arriving later from the selected period.
	old := s.db.RoleCorrections
	s.db.RoleCorrections = append(append([]RoleCorrection(nil), old...), c)
	if err := s.save(); err != nil {
		s.db.RoleCorrections = old
		fail(w, 500, "Falha ao salvar correção")
		return
	}
	reply(w, 200, map[string]int{"events": count})
}
