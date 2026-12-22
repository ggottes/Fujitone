package fujitone

import (
	"encoding/json"
	"io"
	"net/http"
	"os"
	"path/filepath"
	"strings"
	"testing"
)

func TestHistoryRemovePersistsAndFilters(t *testing.T) {
	c := newTestCore(t)
	res := c.Call("historyRemove", `{"trackId":"111"}`)
	if !res.OK {
		t.Fatalf("historyRemove failed: %+v", res.Error)
	}
	if !c.hiddenHistorySet("")["111"] {
		t.Fatal("hidden set does not contain the removed track")
	}
	raw, err := os.ReadFile(filepath.Join(c.rootDir, "cache", "history_hidden.json"))
	if err != nil {
		t.Fatalf("hidden history file: %v", err)
	}
	var doc hiddenHistoryFile
	if err := json.Unmarshal(raw, &doc); err != nil {
		t.Fatalf("hidden history JSON: %v", err)
	}
	if len(doc.Accounts["_default"]) != 1 || doc.Accounts["_default"][0] != "111" {
		t.Fatalf("persisted hides = %+v", doc.Accounts)
	}
	songs := []songJSON{
		{ID: "111", FeedbackToken: "111"},
		{ID: "222", FeedbackToken: "222"},
		{ID: "999", FeedbackToken: "333"},
	}
	filtered := filterHiddenRecent(songs, c.hiddenHistorySet(""))
	if len(filtered) != 2 || filtered[0].ID != "222" || filtered[1].ID != "999" {
		t.Fatalf("filtered = %+v", filtered)
	}
	if res := c.Call("historyRemove", `{"id":""}`); res.OK {
		t.Fatal("historyRemove accepted an empty id")
	}
}

func TestRecentRemoveAlias(t *testing.T) {
	c := newTestCore(t)
	if res := c.Call("recentRemove", `{"id":"42"}`); !res.OK {
		t.Fatalf("recentRemove failed: %+v", res.Error)
	}
	if !c.hiddenHistorySet("")["42"] {
		t.Fatal("recentRemove did not hide the id")
	}
}

func TestActivityWithoutConsentIsNoOp(t *testing.T) {
	c := newTestCore(t)
	for _, args := range []string{
		`{"action":"start","trackId":"123","positionMs":1000,"durationMs":200000}`,
		`{"action":"pause","trackId":"123","positionMs":2000,"durationMs":200000}`,
		`{"action":"end","trackId":"123","positionMs":3000,"reason":7}`,
		`{"action":"seek","trackId":"123","fromMs":1000,"positionMs":5000}`,
		`{"action":"reset"}`,
		`{"action":"off"}`,
	} {
		res := c.Call("activity", args)
		if !res.OK {
			t.Fatalf("activity %s failed: %+v", args, res.Error)
		}
	}
	if res := c.Call("activity", `{"action":"on"}`); res.OK {
		// Signed out: BindPlayback has no account to bind, which is an error
		// the caller ignores rather than a crash.
		t.Fatal("activity on succeeded without a signed-in account")
	}
	if res := c.Call("activity", `not json`); res.OK {
		t.Fatal("activity accepted malformed arguments")
	}
}

func TestMotionEmptyIDsNeedsNoAccount(t *testing.T) {
	c := newTestCore(t)
	res := c.Call("motion", `{"kind":"song","ids":[]}`)
	if !res.OK {
		t.Fatalf("motion failed: %+v", res.Error)
	}
	var out motionJSON
	if err := json.Unmarshal([]byte(res.Data), &out); err != nil {
		t.Fatalf("motion JSON: %v", err)
	}
	if len(out.Items) != 0 {
		t.Fatalf("motion items = %+v, want none", out.Items)
	}
	if res := c.Call("motion", `{"kind":"bogus","id":"1"}`); res.OK {
		t.Fatal("motion accepted an unknown kind with an id")
	}
}

func TestMusicVideoRejectsNonCatalogID(t *testing.T) {
	c := newTestCore(t)
	res := c.Call("musicVideo", `{"trackId":"pl.abc"}`)
	if res.OK || res.Error == nil || res.Error.Code != CodeSongID {
		t.Fatalf("musicVideo non-catalog id = %+v, want song_id", res)
	}
}

func TestVideoBridgeServesRange(t *testing.T) {
	c := newTestCore(t)
	dir := filepath.Join(c.rootDir, "cache", "videos")
	if err := os.MkdirAll(dir, 0o700); err != nil {
		t.Fatal(err)
	}
	path := filepath.Join(dir, "1-best.mp4")
	payload := []byte("0123456789abcdef")
	if err := os.WriteFile(path, payload, 0o600); err != nil {
		t.Fatal(err)
	}
	url, err := c.serveVideoFile("", "1", "best", path)
	if err != nil {
		t.Fatalf("serveVideoFile: %v", err)
	}
	req, err := http.NewRequest(http.MethodGet, url, nil)
	if err != nil {
		t.Fatal(err)
	}
	req.Header.Set("Range", "bytes=4-9")
	resp, err := http.DefaultClient.Do(req)
	if err != nil {
		t.Fatalf("GET %s: %v", url, err)
	}
	defer resp.Body.Close()
	if resp.StatusCode != http.StatusPartialContent {
		t.Fatalf("status = %d, want 206", resp.StatusCode)
	}
	if ct := resp.Header.Get("Content-Type"); ct != "video/mp4" {
		t.Fatalf("Content-Type = %q", ct)
	}
	body, err := io.ReadAll(resp.Body)
	if err != nil {
		t.Fatal(err)
	}
	if string(body) != "456789" {
		t.Fatalf("range body = %q, want 456789", body)
	}
	bad := strings.Replace(url, "/video/", "/stream/", 1)
	if r, err := http.Get(bad); err == nil {
		r.Body.Close()
		if r.StatusCode != http.StatusNotFound {
			t.Fatalf("video token on stream route = %d, want 404", r.StatusCode)
		}
	}
}
