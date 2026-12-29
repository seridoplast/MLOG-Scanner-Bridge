package main

import (
	"encoding/json"
	"path/filepath"
	"strings"
	"testing"
	"time"
)

func Test410RoleCorrectionAndRoster(t *testing.T) {
	s, err := newServer(filepath.Join(t.TempDir(), "dados.json"), 8765)
	if err != nil {
		t.Fatal(err)
	}
	id := strings.Repeat("a", 32)
	s.devices[id] = Device{ID: id, Name: "RAFAEL", MlogOperator: "OLD"}
	s.db.Devices[id] = s.devices[id]
	s.db.RankingParticipants = map[string]bool{id: true}
	s.db.RankingBlacklist = map[string]bool{"old": true}
	start, end, _ := productivityPeriod("day", "2026-11-27", time.Now())
	at := start.UnixMilli() + 1000
	if r, _, _ := s.assignedRole(id, at); r != "separator" {
		t.Fatal(r)
	}
	ev := func(i, kind, code, role string, offset int64) ProductivityEvent {
		return ProductivityEvent{ID: strings.Repeat(i, 32), DeviceID: id, At: at + offset, Kind: kind, Code: code, Role: role, RankName: "RAFAEL", Screen: "conferencia_produto"}
	}
	events := []ProductivityEvent{ev("1", "note", "00000101", "separator", 1), ev("2", "product", "X", "checker", 2), ev("3", "product", "00000102", "checker", 3), ev("4", "product", "X", "separator", 4), ev("5", "product", "00000103", "separator", 5)}
	if err = s.appendProductivity(events); err != nil {
		t.Fatal(err)
	}
	if a := s.roleReport("checker", start, end, "", "", true, true); len(a.Rows) != 0 {
		t.Fatal("TV must not show past checker", a)
	}
	if a := s.roleReport("checker", start, end, "", "", false); a.Products != 1 {
		t.Fatal(a)
	}
	body := map[string]interface{}{"deviceId": id, "start": "2026-11-27", "end": "2026-11-27", "from": "checker", "to": "separator", "confirm": false}
	w := testAPI(t, s, "POST", "/api/admin/role-corrections", "", body)
	if w.Code != 200 || !strings.Contains(w.Body.String(), `"events":2`) {
		t.Fatal(w.Code, w.Body.String())
	}
	body["confirm"] = true
	w = testAPI(t, s, "POST", "/api/admin/role-corrections", "", body)
	if w.Code != 200 {
		t.Fatal(w.Body.String())
	}
	a, b := s.roleReport("separator", start, end, "", "", false), s.roleReport("checker", start, end, "", "", false)
	if a.Products != 2 || a.Completed != 2 || b.Products != 0 {
		t.Fatal(a, b)
	}
	s, err = newServer(s.path, 8765)
	if err != nil {
		t.Fatal(err)
	}
	if len(s.db.RoleCorrections) != 1 || s.roleReport("separator", start, end, "", "", false).Completed != 2 {
		t.Fatal("not persisted")
	}
	// Archived export uses the same overlay, even after live reset.
	s.productivity = nil
	s.db.ProductivityResetAt = end.UnixMilli()
	w = testAPI(t, s, "GET", "/api/admin/export-roles?from=2026-11&to=2026-11", "", nil)
	if w.Code != 200 {
		t.Fatal(w.Body.String())
	}
	w = testAPI(t, s, "GET", "/api/admin/role-corrections", "", nil)
	var cs []RoleCorrection
	if json.Unmarshal(w.Body.Bytes(), &cs) != nil || len(cs) != 1 {
		t.Fatal(w.Body.String())
	}
	w = testAPI(t, s, "POST", "/api/admin/role-corrections", "", map[string]interface{}{"undo": cs[0].ID, "confirm": true})
	if w.Code != 200 || len(s.db.RoleCorrections) != 0 {
		t.Fatal(w.Body.String())
	}
}
func Test410PaddedNote(t *testing.T) {
	for _, c := range []string{"00000101", "00000102", "000000123456789"} {
		if !paddedNote(c) {
			t.Fatal(c)
		}
	}
	for _, c := range []string{"00000000", "00000A12", "7891234567895", "00000017"} {
		if paddedNote(c) {
			t.Fatal(c)
		}
	}
}
