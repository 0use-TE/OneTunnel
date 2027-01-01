// SPDX-License-Identifier: GPL-3.0-or-later
package main

import (
	"fmt"
	"testing"
	"time"

	"github.com/metacubex/mihomo/common/callback"
	C "github.com/metacubex/mihomo/constant"
	"github.com/metacubex/mihomo/tunnel/statistic"
)

type testFlow struct {
	C.Connection
	id   string
	info *statistic.TrackerInfo
}

func (f testFlow) ID() string                   { return f.id }
func (f testFlow) Info() *statistic.TrackerInfo { return f.info }
func (f testFlow) Close() error                 { statistic.DefaultManager.Leave(f); return nil }

func TestFlowLifecycle(t *testing.T) {
	clearRecent()
	defer clearRecent()
	snapshot := func(history bool) []flow { return activitySnapshot(history, "1").(map[string]any)["rows"].([]flow) }
	for n := 0; n < 202; n++ {
		f := testFlow{id: fmt.Sprint(n), info: &statistic.TrackerInfo{
			Start: time.Now(), Metadata: &C.Metadata{Host: "example.org", DstPort: 443, NetWork: C.TCP},
			Chain: C.Chain{"DIRECT", "group"}, ExitType: "Direct", Rule: "Match",
		}}
		statistic.DefaultManager.Join(f)
		if n == 0 {
			rows := snapshot(false)
			if len(rows) != 1 || rows[0].Exit != "Direct" || rows[0].Path != "group → DIRECT" || rows[0].Target != "example.org:443" {
				t.Fatal(rows)
			}
		}
		if !disconnectFlow(f.id) || disconnectFlow(f.id) {
			t.Fatal("unexpected close result")
		}
		f.Close()
	}
	rows := snapshot(true)
	if len(rows) != 200 || rows[0].ID != "201" || rows[199].ID != "2" || rows[0].End == 0 || len(snapshot(false)) != 0 {
		t.Fatal("bad history")
	}
	clearRecent()
	if len(snapshot(true)) != 0 {
		t.Fatal("session reset")
	}
}

type wrappedDirect struct{ C.Conn }

func (wrappedDirect) OneTunnelExit() string     { return "Direct" }
func (wrappedDirect) Chains() C.Chain           { return C.Chain{"local", "routing"} }
func (wrappedDirect) ProviderChains() C.Chain   { return nil }
func (wrappedDirect) RemoteDestination() string { return "" }
func (wrappedDirect) Close() error              { return nil }

func TestWrappedDirect(t *testing.T) {
	defer clearRecent()
	conn := callback.NewCloseCallbackConn(wrappedDirect{}, func() {})
	tracker := statistic.NewTCPTracker(conn, statistic.DefaultManager, &C.Metadata{Host: "example.org", DstPort: 443}, nil, 15, 42, true)
	defer tracker.Close()
	row := capture(tracker)
	if row.Exit != "Direct" || row.Path != "routing → local" || row.Up != 15 || row.Down != 42 {
		t.Fatal(row)
	}
}
