package main

import (
	"net/http"
	"time"
)

// Explicit public projection: do not serialize administrative reports or devices.
type publicRankRow struct {
	Key        string  `json:"key"`
	Name       string  `json:"name"`
	Identified bool    `json:"identified"`
	Products   int     `json:"products"`
	Completed  int     `json:"completed"`
	Notes      int     `json:"notes"`
	Orders     int     `json:"orders"`
	TP         float64 `json:"tp"`
	PPH        float64 `json:"pph"`
	Intervals  int     `json:"intervals"`
}
type publicRankReport struct {
	Rows       []publicRankRow   `json:"rows"`
	Products   int               `json:"products"`
	Completed  int               `json:"completed"`
	Start      string            `json:"start"`
	End        string            `json:"end"`
	ResetAt    int64             `json:"resetAt"`
	Conference *publicRankReport `json:"conference,omitempty"`
}

func projectRank(r productivityReport, speed bool) publicRankReport {
	out := publicRankReport{Rows: []publicRankRow{}, Products: r.Products, Completed: r.Completed, Start: r.Start, End: r.End, ResetAt: r.ResetAt}
	for _, row := range r.Rows {
		if !row.Identified {
			continue
		}
		p := publicRankRow{Key: row.Name, Name: row.Name, Identified: true, Products: row.Products, Completed: row.Completed, Notes: row.Notes, Orders: row.Orders}
		if speed {
			p.TP = row.TP
			p.PPH = row.PPH
			p.Intervals = row.Intervals
		}
		out.Rows = append(out.Rows, p)
	}
	return out
}

// The period and roles come only from administrator-saved TV settings.
func (s *Server) publicRanking(w http.ResponseWriter, r *http.Request) {
	if r.Method != http.MethodGet {
		fail(w, 405, "metodo")
		return
	}
	if !s.TryLock() {
		fail(w, 503, "Servidor ocupado")
		return
	}
	v := s.db.RankingView
	if v.Period == "" {
		v = defaultRankingView()
	}
	resetAt := s.db.ProductivityResetAt
	snapshot := &Server{db: DB{RankingParticipants: copyFlags(s.db.RankingParticipants), RankingBlacklist: copyFlags(s.db.RankingBlacklist), RoleHistory: copyRoles(s.db.RoleHistory), RoleCorrections: append([]RoleCorrection(nil), s.db.RoleCorrections...)}, devices: make(map[string]Device, len(s.devices)), productivity: append([]ProductivityEvent(nil), s.productivity...)}
	for id, d := range s.devices {
		snapshot.devices[id] = d
	}
	s.Unlock()
	start, end, err := productivityPeriod(v.Period, v.Date, time.Now())
	if err != nil {
		fail(w, 500, "Filtro da TV invalido")
		return
	}
	if !v.ShowSpeed && (v.Sort == "tp" || v.Sort == "pph") {
		v.Sort = "products"
	}
	empty := productivityReport{Start: start.Format("2006-01-02"), End: end.AddDate(0, 0, -1).Format("2006-01-02"), ResetAt: resetAt}
	sep, conf := empty, empty
	if !v.HideSeparators {
		sep = snapshot.roleReport("separator", start, end, "", "", true, true)
		sep.ResetAt = resetAt
	}
	if !v.HideCheckers {
		conf = snapshot.roleReport("checker", start, end, "", "", true, true)
		conf.ResetAt = resetAt
	}
	out := projectRank(sep, v.ShowSpeed)
	c := projectRank(conf, v.ShowSpeed)
	out.Conference = &c
	reply(w, 200, map[string]interface{}{"view": v, "report": out})
}
