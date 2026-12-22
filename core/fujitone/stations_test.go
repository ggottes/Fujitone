package fujitone

import (
	"context"
	"encoding/json"
	"errors"
	"testing"

	"github.com/SyngUp/amcore-hiro-go/ampapi/library"
	"github.com/SyngUp/amcore-hiro-go/amsdk"
)

func TestStationNextMapsSongsAndTrimsArgs(t *testing.T) {
	c := newTestCore(t)
	orig := stationNextFetch
	t.Cleanup(func() { stationNextFetch = orig })
	var gotStation string
	var gotLimit int
	stationNextFetch = func(_ *Core, _ string, stationID string, limit int) ([]amsdk.Song, error) {
		gotStation, gotLimit = stationID, limit
		return []amsdk.Song{
			{CatalogID: "s1", Title: "Next One", ArtistName: "Artist", AlbumName: "Album"},
			{CatalogID: "s2", Title: "Next Two", ArtistName: "Artist"},
		}, nil
	}
	res := c.Call("stationNext", `{"stationId":"  ra.u-123 ","limit":5}`)
	if !res.OK || res.Error != nil {
		t.Fatalf("Call(stationNext) = ok=%v error=%+v", res.OK, res.Error)
	}
	if gotStation != "ra.u-123" || gotLimit != 5 {
		t.Fatalf("fetch args = station %q limit %d, want trimmed id and limit 5", gotStation, gotLimit)
	}
	var out recentJSON
	if err := json.Unmarshal([]byte(res.Data), &out); err != nil {
		t.Fatalf("data %q: %v", res.Data, err)
	}
	if len(out.Songs) != 2 || out.Songs[0].ID != "s1" || out.Songs[0].Title != "Next One" || out.Songs[1].Title != "Next Two" {
		t.Fatalf("songs = %+v", out.Songs)
	}
}

func TestStationNextDefaultsLimitAndRejectsEmptyID(t *testing.T) {
	c := newTestCore(t)
	orig := stationNextFetch
	t.Cleanup(func() { stationNextFetch = orig })
	var gotLimit int
	stationNextFetch = func(_ *Core, _ string, _ string, limit int) ([]amsdk.Song, error) {
		gotLimit = limit
		return nil, nil
	}
	if res := c.Call("stationNext", `{"stationId":"ra.1"}`); !res.OK {
		t.Fatalf("stationNext without limit = %+v", res)
	}
	if gotLimit != 25 {
		t.Fatalf("default limit = %d, want 25", gotLimit)
	}
	if res := c.Call("stationNext", `{"stationId":"  "}`); res.OK || res.Error == nil {
		t.Fatalf("stationNext with blank id = %+v, want failure", res)
	}
}

func TestStationNextPropagatesFetchError(t *testing.T) {
	c := newTestCore(t)
	orig := stationNextFetch
	t.Cleanup(func() { stationNextFetch = orig })
	stationNextFetch = func(_ *Core, _ string, _ string, _ int) ([]amsdk.Song, error) {
		return nil, errors.New("offline")
	}
	res := c.Call("stationNext", `{"stationId":"ra.1"}`)
	if res.OK || res.Error == nil {
		t.Fatalf("stationNext error = %+v, want failure", res)
	}
}

func TestCallPersonalStationsMapsAndDeduplicates(t *testing.T) {
	store := &fakeLibrary{
		personalStations: []library.Station{
			{ID: "ra.u-1", Name: "Mertcan's Station", Subtitle: "Made for You", ArtworkURL: "https://art/1", IsLive: false},
			{ID: "ra.u-1", Name: "Duplicate"},
			{ID: "  ", Name: "No Id"},
			{ID: "ra.2", Subtitle: "Fallback Name", WideURL: "https://art/wide/2", Format: "Live", IsLive: true},
		},
	}
	out, err := callPersonalStations(context.Background(), store, "tr", "tok")
	if err != nil {
		t.Fatalf("callPersonalStations: %v", err)
	}
	if len(out) != 2 {
		t.Fatalf("stations = %+v, want 2", out)
	}
	first := out[0]
	if first.ID != "ra.u-1" || first.Name != "Mertcan's Station" || first.Subtitle != "Made for You" || first.ArtworkURL != "https://art/1" {
		t.Fatalf("first station = %+v", first)
	}
	second := out[1]
	if second.Name != "Fallback Name" || second.ArtworkURL != "https://art/wide/2" || !second.Live {
		t.Fatalf("second station = %+v", second)
	}
}

func TestCallPersonalStationsFallsBackToRecentRadio(t *testing.T) {
	store := &fakeLibrary{
		personalStations: nil,
		recentStations:   []library.Station{{ID: "ra.recent", Name: "Your Station", ArtworkURL: "https://art/r"}},
	}
	out, err := callPersonalStations(context.Background(), store, "tr", "tok")
	if err != nil {
		t.Fatalf("callPersonalStations: %v", err)
	}
	if len(out) != 1 || out[0].ID != "ra.recent" || out[0].Name != "Your Station" {
		t.Fatalf("fallback stations = %+v", out)
	}

	failing := &fakeLibrary{
		stationErr:     errors.New("refused"),
		recentStations: []library.Station{{ID: "ra.recent2", Name: "Recent"}},
	}
	out, err = callPersonalStations(context.Background(), failing, "tr", "tok")
	if err != nil || len(out) != 1 || out[0].ID != "ra.recent2" {
		t.Fatalf("fallback after error = %+v, err=%v", out, err)
	}

	empty := &fakeLibrary{}
	out, err = callPersonalStations(context.Background(), empty, "tr", "tok")
	if err != nil || len(out) != 0 {
		t.Fatalf("empty stations = %+v, err=%v, want empty non-error", out, err)
	}
}

func TestCallPersonalStationsPropagatesBothFailures(t *testing.T) {
	store := &fakeLibrary{
		stationErr:       errors.New("personal refused"),
		recentStationErr: errors.New("recent refused"),
	}
	if _, err := callPersonalStations(context.Background(), store, "tr", "tok"); err == nil {
		t.Fatal("callPersonalStations = nil error, want the personal failure")
	}
}
