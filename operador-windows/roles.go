package main

import (
	"archive/zip"
	"bufio"
	"bytes"
	"encoding/json"
	"encoding/xml"
	"fmt"
	"net/http"
	"os"
	"path/filepath"
	"sort"
	"strings"
	"time"
)

type RoleAssignment struct {
	At   int64  `json:"at"`
	Role string `json:"role"`
	Name string `json:"name"`
}

func copyRoles(in map[string][]RoleAssignment) map[string][]RoleAssignment {
	out := map[string][]RoleAssignment{}
	for k, v := range in {
		out[k] = append([]RoleAssignment(nil), v...)
	}
	return out
}
func (s *Server) historicalRole(e ProductivityEvent) (string, string, int64) {
	if e.Role != "" {
		return e.Role, e.RankName, e.RoleSince
	}
	name := s.collectorName(e.DeviceID)
	for i := len(s.db.RoleHistory[e.DeviceID]) - 1; i >= 0; i-- {
		a := s.db.RoleHistory[e.DeviceID][i]
		if a.At <= e.At {
			return a.Role, a.Name, a.At
		}
	}
	// Legacy: only infer from observed conference screens or the previous explicit configuration.
	if strings.HasPrefix(e.Screen, "conferencia_") || (e.Operator != "" && s.db.RankingBlacklist[strings.ToLower(e.Operator)]) {
		return "checker", name, 0
	}
	if s.db.RankingParticipants[e.DeviceID] {
		return "separator", name, 0
	}
	return "unassigned", name, 0
}

// Current roster is administrative, never inferred from a screen or a login.
func (s *Server) assignedRole(id string, at int64) (string, string, int64) {
	name := s.collectorName(id)
	for i := len(s.db.RoleHistory[id]) - 1; i >= 0; i-- {
		a := s.db.RoleHistory[id][i]
		if a.At <= at {
			return a.Role, a.Name, a.At
		}
	}
	if s.db.RankingParticipants[id] {
		return "separator", name, 0
	}
	return "unassigned", name, 0
}
func (s *Server) eventRole(e ProductivityEvent) (string, string, int64) {
	role, name, since := s.historicalRole(e)
	for _, c := range s.db.RoleCorrections {
		if c.DeviceID == e.DeviceID && e.At >= c.Start && e.At < c.End && role == c.From {
			role = c.To
		}
	}
	return role, name, since
}
func (s *Server) roleAdmin(w http.ResponseWriter, r *http.Request) {
	if !s.admin(w, r) {
		return
	}
	if r.Method == "GET" {
		s.Lock()
		defer s.Unlock()
		out := map[string]string{}
		for id := range s.devices {
			role, _, _ := s.assignedRole(id, time.Now().UnixMilli())
			out[id] = role
		}
		reply(w, 200, out)
		return
	}
	if r.Method != "POST" {
		fail(w, 405, "metodo")
		return
	}
	var in struct {
		DeviceID string `json:"deviceId"`
		Role     string `json:"role"`
	}
	if !readJSON(w, r, &in) {
		return
	}
	s.Lock()
	defer s.Unlock()
	if _, ok := s.devices[in.DeviceID]; !ok {
		fail(w, 404, "coletor inexistente")
		return
	}
	if in.Role != "separator" && in.Role != "checker" && in.Role != "unassigned" {
		fail(w, 400, "função inválida")
		return
	}
	old := s.db.RoleHistory
	s.db.RoleHistory = copyRoles(old)
	history := s.db.RoleHistory[in.DeviceID]
	name := s.collectorName(in.DeviceID)
	if len(history) > 0 && history[len(history)-1].Role == in.Role && history[len(history)-1].Name == name {
		reply(w, 200, map[string]bool{"ok": true})
		return
	}
	s.db.RoleHistory[in.DeviceID] = append(history, RoleAssignment{time.Now().UnixMilli(), in.Role, name})
	if err := s.save(); err != nil {
		s.db.RoleHistory = old
		fail(w, 500, "Falha ao gravar função")
		return
	}
	reply(w, 200, map[string]bool{"ok": true})
}
func (s *Server) roleReport(role string, start, end time.Time, selected, search string, includeZero bool, currentOnly ...bool) productivityReport {
	t := &Server{db: DB{RankingParticipants: map[string]bool{}}, devices: map[string]Device{}}
	events := append([]ProductivityEvent(nil), s.productivity...)
	sort.SliceStable(events, func(i, j int) bool { return events[i].At < events[j].At })
	type segment struct {
		role, name string
		at         int64
	}
	segments := map[string]segment{}
	roster := len(currentOnly) > 0 && currentOnly[0]
	now := time.Now().UnixMilli()
	for _, e := range events {
		r, name, _ := s.eventRole(e)
		if name == "" {
			name = s.collectorName(e.DeviceID)
		}
		seg, ok := segments[e.DeviceID]
		if !ok || seg.role != r || seg.name != name {
			seg = segment{r, name, e.At}
			segments[e.DeviceID] = seg
		}
		if r != role {
			continue
		}
		if roster {
			current, _, _ := s.assignedRole(e.DeviceID, now)
			if current != role {
				continue
			}
			name = s.collectorName(e.DeviceID)
		}
		id := fmt.Sprintf("%s:%d:%s", e.DeviceID, seg.at, name)
		// Screen is evidence of activity, not of the assigned function.
		if strings.HasPrefix(e.Screen, "conferencia_") {
			e.Screen = "activity_" + strings.TrimPrefix(e.Screen, "conferencia_")
		}
		e = classifyNoteScan(e)
		e.DeviceID = id
		t.devices[id] = Device{ID: id, Name: name}
		t.db.RankingParticipants[id] = true
		t.productivity = append(t.productivity, e)
	}
	result := t.rankingReport(start, end, selected, search)
	rows := result.Rows[:0]
	for _, row := range result.Rows {
		if row.Products > 0 || row.Completed > 0 || row.NoteScans > 0 || row.Orders > 0 {
			rows = append(rows, row)
		}
	}
	result.Rows = rows
	if includeZero {
		seen := map[string]bool{}
		for _, r := range rows {
			seen[r.Key] = true
		}
		for id, d := range s.devices {
			r, _, _ := s.assignedRole(id, time.Now().UnixMilli())
			if r != role {
				continue
			}
			key := "user:" + strings.ToLower(d.Name)
			if !seen[key] {
				result.Rows = append(result.Rows, &ProductivityRow{Key: key, Name: d.Name, Identified: true, Devices: []string{d.Name}})
				seen[key] = true
			}
		}
	}
	sort.Slice(result.Rows, func(i, j int) bool {
		if result.Rows[i].Products != result.Rows[j].Products {
			return result.Rows[i].Products > result.Rows[j].Products
		}
		return result.Rows[i].Name < result.Rows[j].Name
	})
	return result
}
func xmlText(s string) string {
	var b bytes.Buffer
	_ = xml.EscapeText(&b, []byte(s))
	return b.String()
}
func roleSheet(report productivityReport) string {
	var b strings.Builder
	b.WriteString(`<?xml version="1.0" encoding="UTF-8"?><worksheet xmlns="http://schemas.openxmlformats.org/spreadsheetml/2006/main"><sheetViews><sheetView workbookViewId="0"><pane ySplit="1" topLeftCell="A2" activePane="bottomLeft" state="frozen"/></sheetView></sheetViews><cols><col min="1" max="1" width="34" customWidth="1"/><col min="2" max="6" width="22" customWidth="1"/></cols><sheetData>`)
	row := func(i int, vals ...interface{}) {
		fmt.Fprintf(&b, `<row r="%d">`, i)
		for j, v := range vals {
			ref := fmt.Sprintf("%c%d", 'A'+j, i)
			switch x := v.(type) {
			case string:
				style := ""
				if i == 1 {
					style = ` s="1"`
				}
				fmt.Fprintf(&b, `<c r="%s"%s t="inlineStr"><is><t>%s</t></is></c>`, ref, style, xmlText(x))
			default:
				fmt.Fprintf(&b, `<c r="%s"><v>%v</v></c>`, ref, x)
			}
		}
		b.WriteString(`</row>`)
	}
	row(1, "Nome cadastrado", "Itens", "Notas separadas/conferidas", "Notas bipadas", "Pedidos identificados", "Período")
	for i, r := range report.Rows {
		row(i+2, r.Name, r.Products, r.Completed, r.NoteScans, r.Orders, report.Start+" a "+report.End)
	}
	fmt.Fprintf(&b, `</sheetData><autoFilter ref="A1:F%d"/></worksheet>`, len(report.Rows)+1)
	return b.String()
}
func roleWorkbook(a, b productivityReport) ([]byte, error) {
	var out bytes.Buffer
	z := zip.NewWriter(&out)
	files := map[string]string{
		"[Content_Types].xml":        `<Types xmlns="http://schemas.openxmlformats.org/package/2006/content-types"><Default Extension="rels" ContentType="application/vnd.openxmlformats-package.relationships+xml"/><Default Extension="xml" ContentType="application/xml"/><Override PartName="/xl/styles.xml" ContentType="application/vnd.openxmlformats-officedocument.spreadsheetml.styles+xml"/><Override PartName="/xl/workbook.xml" ContentType="application/vnd.openxmlformats-officedocument.spreadsheetml.sheet.main+xml"/><Override PartName="/xl/worksheets/sheet1.xml" ContentType="application/vnd.openxmlformats-officedocument.spreadsheetml.worksheet+xml"/><Override PartName="/xl/worksheets/sheet2.xml" ContentType="application/vnd.openxmlformats-officedocument.spreadsheetml.worksheet+xml"/></Types>`,
		"_rels/.rels":                `<Relationships xmlns="http://schemas.openxmlformats.org/package/2006/relationships"><Relationship Id="rId1" Type="http://schemas.openxmlformats.org/officeDocument/2006/relationships/officeDocument" Target="xl/workbook.xml"/></Relationships>`,
		"xl/workbook.xml":            `<workbook xmlns="http://schemas.openxmlformats.org/spreadsheetml/2006/main" xmlns:r="http://schemas.openxmlformats.org/officeDocument/2006/relationships"><sheets><sheet name="Separadores" sheetId="1" r:id="rId1"/><sheet name="Conferentes" sheetId="2" r:id="rId2"/></sheets></workbook>`,
		"xl/_rels/workbook.xml.rels": `<Relationships xmlns="http://schemas.openxmlformats.org/package/2006/relationships"><Relationship Id="rId1" Type="http://schemas.openxmlformats.org/officeDocument/2006/relationships/worksheet" Target="worksheets/sheet1.xml"/><Relationship Id="rId2" Type="http://schemas.openxmlformats.org/officeDocument/2006/relationships/worksheet" Target="worksheets/sheet2.xml"/><Relationship Id="rId3" Type="http://schemas.openxmlformats.org/officeDocument/2006/relationships/styles" Target="styles.xml"/></Relationships>`, "xl/styles.xml": `<styleSheet xmlns="http://schemas.openxmlformats.org/spreadsheetml/2006/main"><fonts count="2"><font><sz val="11"/><name val="Calibri"/></font><font><b/><color rgb="FFFFFFFF"/><sz val="11"/><name val="Calibri"/></font></fonts><fills count="3"><fill><patternFill patternType="none"/></fill><fill><patternFill patternType="gray125"/></fill><fill><patternFill patternType="solid"><fgColor rgb="FF17324D"/><bgColor indexed="64"/></patternFill></fill></fills><borders count="1"><border><left/><right/><top/><bottom/><diagonal/></border></borders><cellStyleXfs count="1"><xf numFmtId="0" fontId="0" fillId="0" borderId="0"/></cellStyleXfs><cellXfs count="2"><xf numFmtId="0" fontId="0" fillId="0" borderId="0" xfId="0"/><xf numFmtId="0" fontId="1" fillId="2" borderId="0" xfId="0" applyFont="1" applyFill="1"/></cellXfs><cellStyles count="1"><cellStyle name="Normal" xfId="0" builtinId="0"/></cellStyles></styleSheet>`, "xl/worksheets/sheet1.xml": roleSheet(a), "xl/worksheets/sheet2.xml": roleSheet(b)}
	for k, v := range files {
		f, err := z.Create(k)
		if err != nil {
			return nil, err
		}
		if _, err = f.Write([]byte(v)); err != nil {
			return nil, err
		}
	}
	if err := z.Close(); err != nil {
		return nil, err
	}
	return out.Bytes(), nil
}
func (s *Server) exportRoles(w http.ResponseWriter, r *http.Request) {
	if !s.admin(w, r) {
		return
	}
	if r.Method != "GET" {
		fail(w, 405, "metodo")
		return
	}
	a, e := time.ParseInLocation("2006-01", r.URL.Query().Get("from"), productivityZone)
	b, e2 := time.ParseInLocation("2006-01", r.URL.Query().Get("to"), productivityZone)
	if e != nil || e2 != nil || b.Before(a) || b.After(a.AddDate(5, 0, 0)) {
		fail(w, 400, "Intervalo de meses inválido (até 5 anos)")
		return
	}
	b = b.AddDate(0, 1, 0)
	s.Lock()
	t := &Server{db: DB{RoleHistory: copyRoles(s.db.RoleHistory), RoleCorrections: append([]RoleCorrection(nil), s.db.RoleCorrections...), RankingParticipants: copyFlags(s.db.RankingParticipants), RankingBlacklist: copyFlags(s.db.RankingBlacklist)}, devices: map[string]Device{}, productivity: append([]ProductivityEvent(nil), s.productivity...)}
	for k, v := range s.devices {
		t.devices[k] = v
	}
	deleted := map[string]int64{}
	for k, v := range s.db.DeletedCollectorBefore {
		deleted[k] = v
	}
	archiveRoot := filepath.Join(filepath.Dir(s.path), "historico")
	journal := s.productivityPath()
	s.Unlock()
	if err := t.addArchiveForExport(archiveRoot, journal, deleted, a, b); err != nil {
		fail(w, 500, "Falha ao ler histórico arquivado: "+err.Error())
		return
	}
	data, err := roleWorkbook(t.roleReport("separator", a, b, "", "", false), t.roleReport("checker", a, b, "", "", false))
	if err != nil {
		fail(w, 500, "Falha ao exportar")
		return
	}
	w.Header().Set("Content-Type", "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet")
	w.Header().Set("Content-Disposition", `attachment; filename="produtividade.xlsx"`)
	w.Write(data)
}

// Read only retained journal/archives; reset affects live ranking, not the exported historical archive.
// Deleted collectors are excluded even if a backup still contains their old events.
func (s *Server) addArchiveForExport(root, journal string, deleted map[string]int64, start, end time.Time) error {
	seen := map[string]bool{}
	for _, e := range s.productivity {
		seen[e.key()] = true
	}
	read := func(path string) error {
		f, err := os.Open(path)
		if os.IsNotExist(err) {
			return nil
		}
		if err != nil {
			return err
		}
		defer f.Close()
		scan := bufio.NewScanner(f)
		scan.Buffer(make([]byte, 4096), 1024*1024)
		for scan.Scan() {
			var b productivityBatch
			if err := json.Unmarshal(scan.Bytes(), &b); err != nil {
				return fmt.Errorf("%s: registro inválido", filepath.Base(path))
			}
			for _, e := range b.Events {
				if e.At <= deleted[e.DeviceID] || e.At >= end.UnixMilli() || seen[e.key()] {
					continue
				}
				seen[e.key()] = true
				s.productivity = append(s.productivity, e)
			}
		}
		return scan.Err()
	}
	if err := read(journal); err != nil {
		return err
	}
	if _, err := os.Stat(root); os.IsNotExist(err) {
		return nil
	}
	return filepath.WalkDir(root, func(path string, d os.DirEntry, err error) error {
		if err != nil {
			return err
		}
		if !d.IsDir() && strings.HasSuffix(path, "-produtividade.jsonl") {
			return read(path)
		}
		return nil
	})
}
