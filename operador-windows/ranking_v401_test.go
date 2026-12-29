package main

import (
	"os"
	"path/filepath"
	"strings"
	"testing"
	"time"
)

func TestUniqueItemsPerNoteAndZeroParticipants(t *testing.T) {
	s, err := newServer(filepath.Join(t.TempDir(), "dados.json"), 8765)
	if err != nil {
		t.Fatal(err)
	}
	a, b := strings.Repeat("a", 32), strings.Repeat("b", 32)
	for id, name := range map[string]string{a: "Arthur", b: "Sem bipes"} {
		w := testAPI(t, s, "POST", "/api/device/heartbeat", s.db.Token, map[string]interface{}{"id": id, "name": name, "battery": 80})
		if w.Code != 200 {
			t.Fatal(w.Body.String())
		}
		w = testAPI(t, s, "POST", "/api/admin/ranking-settings", "", map[string]interface{}{"deviceId": id, "enabled": true})
		if w.Code != 200 {
			t.Fatal(w.Body.String())
		}
	}
	start, end, _ := productivityPeriod("day", "2026-11-27", time.Now())
	at := start.UnixMilli() + 10000
	makeEvent := func(kind, code string, dt int64) ProductivityEvent {
		return ProductivityEvent{DeviceID: a, Kind: kind, Code: code, Operator: "ARTHURJ", At: at + dt}
	}
	s.productivity = []ProductivityEvent{makeEvent("note", "001", 0), makeEvent("product", "789", 1000), makeEvent("product", "789", 2000), makeEvent("product", "790", 3000), makeEvent("note", "001", 4000), makeEvent("product", "789", 5000), makeEvent("note", "002", 6000), makeEvent("product", "789", 7000), makeEvent("product", "789", 8000)}
	// Offline batches arrive out of order.
	s.productivity[0], s.productivity[8] = s.productivity[8], s.productivity[0]
	r := s.rankingReport(start, end, "user:arthur", "")
	if len(r.Rows) != 2 || r.Products != 3 || r.Completed != 1 || r.Rows[1].Products != 0 || r.Sessions[1].Products != 2 || r.Sessions[0].Products != 1 {
		t.Fatalf("wrong unique counts: %+v rows %+v sessions %+v", r, r.Rows, r.Sessions)
	}
	if len(r.Details) == 0 {
		t.Fatal("missing details")
	}
}
func TestRankingViewAndProtectedReset(t *testing.T) {
	s, err := newServer(filepath.Join(t.TempDir(), "dados.json"), 8765)
	if err != nil {
		t.Fatal(err)
	}
	w := testAPI(t, s, "GET", "/api/admin/ranking-view", "", nil)
	if w.Code != 200 || !strings.Contains(w.Body.String(), `"period":"day"`) || !strings.Contains(w.Body.String(), `"sort":"products"`) {
		t.Fatal(w.Body.String())
	}
	w = testAPI(t, s, "POST", "/api/admin/ranking-view", "", RankingView{Period: "week", Sort: "completed"})
	if w.Code != 200 {
		t.Fatal(w.Body.String())
	}
	a := strings.Repeat("a", 32)
	w = testAPI(t, s, "POST", "/api/device/heartbeat", s.db.Token, map[string]interface{}{"id": a, "name": "A", "battery": 80})
	if w.Code != 200 {
		t.Fatal(w.Body.String())
	}
	old := ProductivityEvent{DeviceID: a, ID: strings.Repeat("1", 32), At: time.Now().Add(-time.Hour).UnixMilli(), Kind: "product", Code: "123"}
	if err = s.appendProductivity([]ProductivityEvent{old}); err != nil {
		t.Fatal(err)
	}
	w = testAPI(t, s, "POST", "/api/admin/productivity/reset", "", map[string]interface{}{"password": "wrong", "confirm": true})
	if w.Code != 403 || len(s.productivity) != 1 {
		t.Fatal("unauthorized reset")
	}
	password := os.Getenv("TEST_RESET_PASSWORD")
	if password == "" {
		t.Skip("set TEST_RESET_PASSWORD to validate authorized reset")
	}
	w = testAPI(t, s, "POST", "/api/admin/productivity/reset", "", map[string]interface{}{"password": password, "confirm": false})
	if w.Code != 403 {
		t.Fatal("reset without confirmation")
	}
	w = testAPI(t, s, "POST", "/api/admin/productivity/reset", "", map[string]interface{}{"password": password, "confirm": true})
	if w.Code != 200 || len(s.productivity) != 0 {
		t.Fatal(w.Body.String())
	}
	cutoff := s.db.ProductivityResetAt
	s, err = newServer(s.path, 8765)
	if err != nil || s.db.ProductivityResetAt != cutoff || len(s.productivity) != 0 || s.db.RankingView.Period != "week" {
		t.Fatal("reset or filters not durable", err)
	}
	newer := old
	newer.ID = strings.Repeat("2", 32)
	newer.At = cutoff + 1
	w = testAPI(t, s, "POST", "/api/device/productivity", s.db.Token, map[string]interface{}{"id": a, "events": []ProductivityEvent{old, newer}})
	if w.Code != 200 || len(s.productivity) != 1 || s.productivity[0].ID != newer.ID {
		t.Fatal("offline replay after reset", w.Body.String())
	}
}
