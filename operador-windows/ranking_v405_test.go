package main

import (
	"path/filepath"
	"strings"
	"testing"
	"time"
)

func TestV405HeaderFallbackAndItemReset(t *testing.T) {
	s, err := newServer(filepath.Join(t.TempDir(), "dados.json"), 8765)
	if err != nil {
		t.Fatal(err)
	}
	id := strings.Repeat("a", 32)
	s.devices[id] = Device{ID: id, Name: "A"}
	s.db.RankingParticipants = map[string]bool{id: true}
	start, end, _ := productivityPeriod("day", "2026-11-27", time.Now())
	at := start.UnixMilli() + 10000
	ev := func(k, c, o string, d int64) ProductivityEvent {
		return ProductivityEvent{DeviceID: id, Operator: "USER", Kind: k, Code: c, Order: o, At: at + d, Screen: "separacao"}
	}
	s.productivity = []ProductivityEvent{ev("order", "148868", "148868", 0), ev("product", "X", "148868", 100), ev("product", "X", "148868", 200), ev("product", "X", "148869", 300), ev("order", "148869", "148869", 400), ev("product", "Y", "148869", 500)}
	r := s.rankingReport(start, end, "", "")
	if r.Completed != 1 || r.Products != 3 || len(r.Sessions) != 2 || r.Sessions[1].Finished != at+300 || r.Sessions[1].Products != 1 {
		t.Fatalf("unexpected report: %+v sessions %+v", r, r.Sessions)
	}
	s.productivity = []ProductivityEvent{ev("note", "N1", "", 0), ev("product", "X", "148868", 100), ev("note", "N2", "", 200), ev("product", "X", "148869", 300)}
	r = s.rankingReport(start, end, "", "")
	if r.Completed != 1 || r.Products != 2 {
		t.Fatalf("unexpected note transition: %+v", r)
	}
}
