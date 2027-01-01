// SPDX-License-Identifier: GPL-3.0-or-later
package main

import (
	"encoding/json"
	"slices"
	"strings"
	"sync"
	"time"

	"github.com/metacubex/mihomo/tunnel/statistic"
)

type flow struct {
	ID, Network, Source, Target, IP, Rule, Path, Exit string
	Start, End, Up, Down                              int64
}

func capture(t statistic.Tracker) flow {
	i := t.Info()
	m := i.Metadata
	ip := ""
	if m.DstIP.IsValid() {
		ip = m.DstIP.String()
	}
	chain := slices.Clone(i.Chain)
	slices.Reverse(chain)
	return flow{t.ID(), m.NetWork.String(), m.SourceAddress(), m.RemoteAddress(), ip,
		strings.TrimSpace(i.Rule + " " + i.RulePayload), strings.Join(chain, " → "), i.ExitType,
		i.Start.UnixMilli(), 0, i.UploadTotal.Load(), i.DownloadTotal.Load()}
}

var recent struct {
	sync.Mutex
	rows [200]flow
	next int
}

func init() {
	statistic.OneTunnelClosed = func(t statistic.Tracker) {
		row := capture(t)
		row.End = time.Now().UnixMilli()
		recent.Lock()
		recent.rows[recent.next] = row
		recent.next = (recent.next + 1) % len(recent.rows)
		recent.Unlock()
	}
}

func clearRecent() {
	recent.Lock()
	clear(recent.rows[:])
	recent.next = 0
	recent.Unlock()
}

func activitySnapshot(history bool, generation string) any {
	rows := make([]flow, 0, 200)
	if history {
		recent.Lock()
		for n := range len(recent.rows) {
			r := recent.rows[(recent.next+len(recent.rows)-1-n)%len(recent.rows)]
			if r.ID == "" {
				break
			}
			rows = append(rows, r)
		}
		recent.Unlock()
	} else {
		statistic.DefaultManager.Range(func(t statistic.Tracker) bool {
			rows = append(rows, capture(t))
			return true
		})
		slices.SortFunc(rows, func(a, b flow) int { return int(b.Start - a.Start) })
	}
	// Keep UTF-16 Messenger replies comfortably below Binder's transaction limit.
	total := len(rows)
	budget := 220 * 1024
	for n, r := range rows {
		data, _ := json.Marshal(r)
		budget -= len(data) + 1
		if budget < 0 {
			rows = rows[:n]
			break
		}
	}
	up, down := statistic.DefaultManager.Now()
	return map[string]any{"rows": rows, "total": total, "up": up, "down": down, "generation": generation}
}

func disconnectFlow(id string) bool {
	t := statistic.DefaultManager.Get(id)
	return t != nil && t.Close() == nil
}
