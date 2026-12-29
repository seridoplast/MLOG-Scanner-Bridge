package main

import (
	"crypto/sha256"
	"crypto/subtle"
	"encoding/hex"
	"net/http"
	"time"
)

type RankingView struct {
	HideSeparators bool   `json:"hideSeparators"`
	HideCheckers   bool   `json:"hideCheckers"`
	ShowSpeed      bool   `json:"showSpeed"`
	Period         string `json:"period"`
	Date           string `json:"date"`
	Sort           string `json:"sort"`
}

func defaultRankingView() RankingView { return RankingView{Period: "day", Sort: "products"} }
func (s *Server) rankingView(w http.ResponseWriter, r *http.Request) {
	if !s.admin(w, r) {
		return
	}
	if r.Method == "GET" {
		s.Lock()
		v := s.db.RankingView
		s.Unlock()
		if v.Period == "" {
			v = defaultRankingView()
		}
		reply(w, 200, v)
		return
	}
	if r.Method != "POST" {
		fail(w, 405, "metodo")
		return
	}
	var v RankingView
	if !readJSON(w, r, &v) {
		return
	}
	if _, _, err := productivityPeriod(v.Period, v.Date, time.Now()); err != nil {
		fail(w, 400, "período inválido")
		return
	}
	switch v.Sort {
	case "products", "completed", "notes", "orders", "tp", "pph":
	default:
		fail(w, 400, "indicador inválido")
		return
	}
	s.Lock()
	defer s.Unlock()
	old := s.db.RankingView
	s.db.RankingView = v
	if err := s.save(); err != nil {
		s.db.RankingView = old
		fail(w, 500, "não foi possível salvar filtros")
		return
	}
	reply(w, 200, v)
}

// Secondary confirmation, not a replacement for local/HTTPS admin authentication.
// The requested password is not embedded as plaintext or sent to the browser.
func validResetPassword(password string) bool {
	if len(password) > 256 {
		return false
	}
	h := sha256.Sum256([]byte("e2d250af21b4678907da60594227f7b9" + password))
	for i := 1; i < 100000; i++ {
		h = sha256.Sum256(h[:])
	}
	expected, _ := hex.DecodeString("57ca827e335091252c7d0855aa923b9bb6db05c284cb7b9e09ac6402a16883d6")
	return subtle.ConstantTimeCompare(h[:], expected) == 1
}
func (s *Server) resetProductivity(w http.ResponseWriter, r *http.Request) {
	if !s.admin(w, r) {
		return
	}
	if r.Method != "POST" {
		fail(w, 405, "metodo")
		return
	}
	var body struct {
		Password string `json:"password"`
		Confirm  bool   `json:"confirm"`
	}
	if !readJSON(w, r, &body) {
		return
	}
	if !body.Confirm || !validResetPassword(body.Password) {
		fail(w, 403, "Senha de reset incorreta ou confirmação ausente")
		return
	}
	s.Lock()
	defer s.Unlock()
	old := s.db.ProductivityResetAt
	cutoff := time.Now().UnixMilli()
	if cutoff < old {
		cutoff = old
	}
	s.db.ProductivityResetAt = cutoff
	if err := s.save(); err != nil {
		s.db.ProductivityResetAt = old
		fail(w, 500, "não foi possível salvar o reset")
		return
	}
	// Persist the cutoff first. Late offline replay is acknowledged but not counted.
	s.productivity = nil
	s.productivityIDs = map[string]bool{}
	// Keep the original journal on disk until routine compaction; it is excluded on reload.
	reply(w, 200, map[string]interface{}{"ok": true, "resetAt": cutoff})
}
