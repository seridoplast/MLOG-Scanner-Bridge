package main

import (
	"path/filepath"
	"strings"
	"testing"
)

func TestSpeedDisplayPreferencePersists(t *testing.T) {
	path := filepath.Join(t.TempDir(), "dados.json")
	s, err := newServer(path, 8765)
	if err != nil {
		t.Fatal(err)
	}
	w := testAPI(t, s, "GET", "/api/admin/ranking-view", "", nil)
	if w.Code != 200 || !strings.Contains(w.Body.String(), `"showSpeed":false`) {
		t.Fatal(w.Body.String())
	}
	w = testAPI(t, s, "POST", "/api/admin/ranking-view", "", RankingView{Period: "day", Sort: "products", ShowSpeed: true})
	if w.Code != 200 {
		t.Fatal(w.Body.String())
	}
	s, err = newServer(path, 8765)
	if err != nil || !s.db.RankingView.ShowSpeed {
		t.Fatal("speed setting not saved", err)
	}
	w = testAPI(t, s, "POST", "/api/admin/ranking-view", "", RankingView{Period: "day", Sort: "products"})
	if w.Code != 200 || s.db.RankingView.ShowSpeed {
		t.Fatal(w.Body.String())
	}
}
