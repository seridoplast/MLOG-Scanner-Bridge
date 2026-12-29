package main

import (
	"archive/zip"
	"bytes"
	"io"
	"os"
	"path/filepath"
	"strings"
	"testing"
	"time"
)

func TestRoleHistoryAndExcel407(t *testing.T) {
	s, e := newServer(filepath.Join(t.TempDir(), "dados.json"), 8765)
	if e != nil {
		t.Fatal(e)
	}
	id := strings.Repeat("a", 32)
	s.devices[id] = Device{ID: id, Name: "RAFAEL"}
	s.db.Devices[id] = s.devices[id]
	start, end, _ := productivityPeriod("month", "2026-11-27", time.Now())
	at := start.UnixMilli() + 10000
	s.db.RoleHistory = map[string][]RoleAssignment{id: {{at, "separator", "RAFAEL"}, {at + 10000, "checker", "RAFAEL"}}}
	events := []ProductivityEvent{{ID: strings.Repeat("1", 32), At: at + 100, DeviceID: id, Operator: "RAF", Kind: "note", Code: "1", Screen: "notas"}, {ID: strings.Repeat("2", 32), At: at + 200, DeviceID: id, Operator: "RAF", Kind: "product", Code: "789", Screen: "separacao"}, {ID: strings.Repeat("3", 32), At: at + 300, DeviceID: id, Operator: "RAF", Kind: "note", Code: "2", Screen: "notas"}, {ID: strings.Repeat("4", 32), At: at + 10100, DeviceID: id, Operator: "RAF", Kind: "note", Code: "3", Screen: "conferencia_venda"}, {ID: strings.Repeat("5", 32), At: at + 10200, DeviceID: id, Operator: "RAF", Kind: "product", Code: "789", Screen: "conferencia_produto"}, {ID: strings.Repeat("6", 32), At: at + 10300, DeviceID: id, Operator: "RAF", Kind: "note", Code: "4", Screen: "conferencia_venda"}}
	for i := range events {
		events[i].Role, events[i].RankName, events[i].RoleSince = s.eventRole(events[i])
	}
	if err := s.appendProductivity(events); err != nil {
		t.Fatal(err)
	}
	a, b := s.roleReport("separator", start, end, "", "", false), s.roleReport("checker", start, end, "", "", false)
	if a.Products != 1 || b.Products != 1 || a.Completed != 1 || b.Completed != 1 || len(a.Rows) != 1 || len(b.Rows) != 1 {
		t.Fatalf("separator %+v checker %+v", a, b)
	}
	s.db.RoleHistory[id] = append(s.db.RoleHistory[id], RoleAssignment{at + 20000, "separator", "RAFAEL"})
	if s.roleReport("checker", start, end, "", "", false).Products != 1 {
		t.Fatal("past role changed")
	}
	data, err := roleWorkbook(a, b)
	if err != nil {
		t.Fatal(err)
	}
	z, err := zip.NewReader(bytes.NewReader(data), int64(len(data)))
	if err != nil {
		t.Fatal(err)
	}
	count := 0
	for _, f := range z.File {
		if strings.HasPrefix(f.Name, "xl/worksheets/sheet") {
			r, _ := f.Open()
			x, _ := io.ReadAll(r)
			r.Close()
			if !strings.Contains(string(x), "RAFAEL") {
				t.Fatal(f.Name)
			}
			count++
		}
	}
	if count != 2 {
		t.Fatal(count)
	}
	s.db.ProductivityResetAt = at + 20000
	s.productivity = nil
	w := testAPI(t, s, "GET", "/api/admin/export-roles?from=2026-11&to=2026-11", "", nil)
	if w.Code != 200 {
		t.Fatal(w.Body.String())
	}
	if z, e := zip.NewReader(bytes.NewReader(w.Body.Bytes()), int64(w.Body.Len())); e != nil || len(z.File) < 6 {
		t.Fatal(e)
	}
	if os.Getenv("WRITE_TEST_XLSX") != "" {
		_ = os.WriteFile(os.Getenv("WRITE_TEST_XLSX"), w.Body.Bytes(), 0600)
	}
}
