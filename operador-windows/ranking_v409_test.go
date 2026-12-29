package main

import (
	"path/filepath"
	"strings"
	"testing"
	"time"
)

func Test409NoteBoundaries(t *testing.T) {
	s, err := newServer(filepath.Join(t.TempDir(), "dados.json"), 8765)
	if err != nil {
		t.Fatal(err)
	}
	id := strings.Repeat("a", 32)
	s.devices[id] = Device{ID: id, Name: "Operador A"}
	s.db.RankingParticipants = map[string]bool{id: true}
	start, end, _ := productivityPeriod("day", "2026-11-30", time.Now())
	at := start.UnixMilli() + 10000
	event := func(kind, code, order, op string, n int64) ProductivityEvent {
		return ProductivityEvent{DeviceID: id, Kind: kind, Code: code, Order: order, Operator: op, At: at + n*1000, Screen: "separacao"}
	}
	cases := []struct {
		name                       string
		events                     []ProductivityEvent
		completed, items, sessions int
	}{
		{"header changes despite stale login", []ProductivityEvent{event("note", "N1", "", "OLD", 0), event("order", "101", "101", "OLD", 1), event("product", "X", "101", "OLD", 2), event("order", "102", "102", "NEW", 3), event("product", "X", "102", "NEW", 4), event("order", "102", "102", "NEW", 5)}, 1, 2, 2},
		{"product header fallback despite stale login", []ProductivityEvent{event("order", "101", "101", "OLD", 0), event("product", "X", "101", "OLD", 1), event("product", "X", "102", "NEW", 2)}, 1, 2, 2},
		{"header only note with no items followed by scan", []ProductivityEvent{event("order", "101", "101", "OLD", 0), event("note", "N2", "", "OLD", 1), event("order", "102", "102", "OLD", 2)}, 1, 0, 2},
		{"previous header lingering after explicit note", []ProductivityEvent{event("note", "N1", "", "OLD", 0), event("order", "101", "101", "OLD", 1), event("product", "X", "101", "OLD", 2), event("note", "N2", "", "OLD", 3), event("order", "101", "101", "OLD", 4), event("product", "X", "101", "OLD", 5), event("order", "102", "102", "OLD", 6), event("product", "X", "102", "OLD", 7)}, 1, 2, 2},
		{"repeat same note and login change alone", []ProductivityEvent{event("note", "N1", "", "OLD", 0), event("order", "101", "101", "OLD", 1), event("product", "X", "101", "OLD", 2), event("note", "N1", "", "NEW", 3), event("order", "101", "101", "NEW", 4)}, 0, 1, 1},
		{"offline records arrive out of order", []ProductivityEvent{event("note", "N2", "", "NEW", 3), event("product", "X", "101", "OLD", 2), event("order", "102", "102", "NEW", 4), event("note", "N1", "", "OLD", 0), event("order", "101", "101", "OLD", 1), event("product", "X", "102", "NEW", 5)}, 1, 2, 2},
	}
	for _, c := range cases {
		t.Run(c.name, func(t *testing.T) {
			s.productivity = c.events
			r := s.rankingReport(start, end, "", "")
			if r.Completed != c.completed || r.Products != c.items || len(r.Sessions) != c.sessions {
				t.Fatalf("completed=%d items=%d sessions=%+v", r.Completed, r.Products, r.Sessions)
			}
			if r.Sessions[0].Finished != 0 {
				t.Fatal("last session must stay open")
			}
			// Real production views go through the role report, not just legacy ranking.
			for i := range s.productivity {
				s.productivity[i].Role = "separator"
				s.productivity[i].RankName = "Operador A"
			}
			rr := s.roleReport("separator", start, end, "", "", false)
			if rr.Completed != c.completed || rr.Products != c.items {
				t.Fatalf("role report %+v", rr)
			}
			for i := range s.productivity {
				s.productivity[i].Role = "checker"
				s.productivity[i].Screen = "conferencia_produto"
			}
			cr := s.roleReport("checker", start, end, "", "", false)
			if cr.Completed != c.completed || cr.Products != c.items {
				t.Fatalf("checker report %+v", cr)
			}
		})
	}
}
