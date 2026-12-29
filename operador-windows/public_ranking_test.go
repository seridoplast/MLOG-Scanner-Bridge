package main

import (
	"encoding/json"
	"net/http/httptest"
	"path/filepath"
	"strings"
	"testing"
	"time"
)

func TestPublicRanking412(t *testing.T) {
	s, e := newServer(filepath.Join(t.TempDir(), "dados.json"), 8765)
	if e != nil {
		t.Fatal(e)
	}
	id := strings.Repeat("a", 32)
	other := strings.Repeat("b", 32)
	s.devices[id] = Device{ID: id, Name: "ANDERSON", MlogOperator: "SECRET_OPERATOR"}
	s.devices[other] = Device{ID: other, Name: "DIOGO"}
	s.db.RankingParticipants = map[string]bool{id: true, other: true}
	s.db.RankingView = RankingView{Period: "day", Date: "2026-11-27", Sort: "products", HideCheckers: true}
	start, _, _ := productivityPeriod("day", "2026-11-27", time.Now())
	s.productivity = []ProductivityEvent{{ID: "1", DeviceID: id, At: start.UnixMilli() + 1000, Kind: "note", Code: "00000101", Role: "separator", RankName: "ANDERSON"}, {ID: "2", DeviceID: id, At: start.UnixMilli() + 2000, Kind: "product", Code: "SECRET_BARCODE", Role: "separator", RankName: "ANDERSON"}}
	h := s.webAdminHandler("test@123")
	call := func(method, path string) *httptest.ResponseRecorder {
		r := httptest.NewRequest(method, "https://central.local"+path, nil)
		r.RemoteAddr = "192.168.0.35:1234"
		if method != "GET" && method != "HEAD" {
			r.Header.Set("Origin", "https://central.local")
		}
		w := httptest.NewRecorder()
		h.ServeHTTP(w, r)
		return w
	}
	page := call("GET", "/?ranking=1")
	if page.Code != 200 || strings.Contains(page.Body.String(), "/api/admin/") || !strings.Contains(page.Body.String(), "/api/ranking/live") {
		t.Fatal("public page", page.Code)
	}
	for _, p := range []string{"/assets/app-icon.png", "/assets/seridoplast-h1.png"} {
		if w := call("GET", p); w.Code != 200 {
			t.Fatal(p, w.Code)
		}
	}
	w := call("GET", "/api/ranking/live?period=month&date=2025-01-01&operator=anything")
	if w.Code != 200 {
		t.Fatal(w.Code, w.Body.String())
	}
	var result struct {
		View   RankingView      `json:"view"`
		Report publicRankReport `json:"report"`
	}
	if err := json.Unmarshal(w.Body.Bytes(), &result); err != nil {
		t.Fatal(err)
	}
	if result.View.Date != "2026-11-27" || result.Report.Products != 1 || len(result.Report.Rows) != 2 || len(result.Report.Conference.Rows) != 0 {
		t.Fatal(result)
	}
	for _, v := range []string{"SECRET_BARCODE", "SECRET_OPERATOR", id, "00000101", `"sessions"`, `"details"`, `"devices"`, s.db.Token} {
		if strings.Contains(w.Body.String(), v) {
			t.Fatal("leaked", v)
		}
	}
	for _, p := range []string{"/api/admin/state", "/api/admin/productivity?ranking=1", "/api/admin/ranking-view", "/api/admin/export-roles", "/api/admin/roles", "/api/admin/role-corrections"} {
		if w := call("GET", p); w.Code != 401 {
			t.Fatal(p, w.Code)
		}
	}
	for _, p := range []string{"/api/admin/ranking-view", "/api/admin/productivity/reset", "/api/admin/device/command", "/api/admin/role-corrections"} {
		if w := call("POST", p); w.Code != 401 {
			t.Fatal(p, w.Code)
		}
	}
	if w := call("POST", "/api/ranking/live"); w.Code != 405 {
		t.Fatal(w.Code)
	}
	if w := call("GET", "/"); w.Code != 303 || w.Header().Get("Location") != "/login" {
		t.Fatal(w.Code, w.Header())
	}
}
