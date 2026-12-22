package fujitone

import (
	"context"
	"encoding/json"
	"errors"
	"strings"
	"testing"

	"github.com/SyngUp/amcore-hiro-go/ampapi"
	"github.com/SyngUp/amcore-hiro-go/ampapi/browse"
	"github.com/SyngUp/amcore-hiro-go/amsdk"
)

// fakePageBrowser implements pageBrowser with canned pages so the page kind
// dispatch is tested without any network.
type fakePageBrowser struct {
	album          *browse.RichAlbumPage
	playlist       *browse.RichPlaylistPage
	artist         *browse.RichArtistPage
	curator        *browse.Page
	multiroom      *browse.Page
	room           *browse.Page
	grouping       *browse.Page
	recommendation *browse.Page
	err            error
	calls          []string
}

func (f *fakePageBrowser) record(name string) { f.calls = append(f.calls, name) }

func (f *fakePageBrowser) RichAlbum(context.Context, string, string, browse.DetailOptions) (*browse.RichAlbumPage, error) {
	f.record("album")
	if f.err != nil {
		return nil, f.err
	}
	return f.album, nil
}

func (f *fakePageBrowser) RichPlaylist(context.Context, string, string, browse.DetailOptions) (*browse.RichPlaylistPage, error) {
	f.record("playlist")
	if f.err != nil {
		return nil, f.err
	}
	return f.playlist, nil
}

func (f *fakePageBrowser) RichArtist(context.Context, string, string, browse.DetailOptions) (*browse.RichArtistPage, error) {
	f.record("artist")
	if f.err != nil {
		return nil, f.err
	}
	return f.artist, nil
}

func (f *fakePageBrowser) Curator(context.Context, string, string, browse.EditorialOptions) (*browse.Page, error) {
	f.record("curator")
	return f.curator, f.err
}

func (f *fakePageBrowser) MultiRoom(context.Context, string, string, browse.EditorialOptions) (*browse.Page, error) {
	f.record("multiroom")
	return f.multiroom, f.err
}

func (f *fakePageBrowser) Room(context.Context, string, string, browse.EditorialOptions) (*browse.Page, error) {
	f.record("room")
	return f.room, f.err
}

func (f *fakePageBrowser) Grouping(context.Context, string, string, browse.EditorialOptions) (*browse.Page, error) {
	f.record("grouping")
	return f.grouping, f.err
}

func (f *fakePageBrowser) RecommendationSeeAll(context.Context, string, string, browse.ListenNowOptions) (*browse.Page, error) {
	f.record("recommendation")
	return f.recommendation, f.err
}

func decodePageResult(t *testing.T, res *Result) pageJSON {
	t.Helper()
	if !res.OK || res.Error != nil {
		t.Fatalf("page result = ok=%v error=%+v, want ok", res.OK, res.Error)
	}
	var out pageJSON
	if err := json.Unmarshal([]byte(res.Data), &out); err != nil {
		t.Fatalf("page JSON %q: %v", res.Data, err)
	}
	return out
}

func samplePage() *browse.Page {
	return &browse.Page{
		Title: "Editorial Room",
		Sections: []browse.Section{{
			Title: "Featured",
			Style: browse.ShelfHero,
			Items: []browse.Item{
				{Kind: browse.ItemPlaylist, ID: "pl.1", Title: "A Mix", Subtitle: "Apple Music"},
				{
					Kind:   browse.ItemLink,
					ID:     "link-1",
					Title:  "Charts",
					URL:    "https://music.apple.com/us/charts",
					Target: &browse.StoreTarget{Kind: browse.TargetCharts, GenreID: "20", Path: "/charts"},
				},
			},
			MoreTarget: &browse.StoreTarget{Kind: browse.TargetRoom, ID: "ra.room.9", Path: "/rooms/9"},
			Next:       "next-token",
		}},
		Next: "page-next",
	}
}

func TestPageWithEditorialKinds(t *testing.T) {
	c := newTestCore(t)
	for _, kind := range []string{"curator", "multiroom", "room", "grouping", "recommendation"} {
		t.Run(kind, func(t *testing.T) {
			fake := &fakePageBrowser{
				curator:        samplePage(),
				multiroom:      samplePage(),
				room:           samplePage(),
				grouping:       samplePage(),
				recommendation: samplePage(),
			}
			res := c.pageWith("", fake, "tr", "tok", kind, "id-1")
			out := decodePageResult(t, res)
			if out.Kind != kind {
				t.Fatalf("kind = %q, want %q", out.Kind, kind)
			}
			if out.Title != "Editorial Room" || len(out.Sections) != 1 {
				t.Fatalf("page = %+v", out)
			}
			sec := out.Sections[0]
			if sec.Kind != "hero" || len(sec.Items) != 2 {
				t.Fatalf("section = %+v", sec)
			}
			if sec.MoreKind != "room" || sec.MoreID != "ra.room.9" || sec.MorePath != "/rooms/9" || sec.Next != "next-token" {
				t.Fatalf("section more = %+v", sec)
			}
			link := sec.Items[1]
			if link.Kind != "link" || link.TargetKind != "charts" || link.TargetGenreID != "20" || link.TargetPath != "/charts" {
				t.Fatalf("link item = %+v", link)
			}
			if out.Next != "page-next" {
				t.Fatalf("next = %q, want page-next", out.Next)
			}
			if len(fake.calls) != 1 || fake.calls[0] != kind {
				t.Fatalf("calls = %v, want [%s]", fake.calls, kind)
			}
		})
	}
}

func TestPageWithAlbumPlaylistArtist(t *testing.T) {
	c := newTestCore(t)
	t.Run("album", func(t *testing.T) {
		fake := &fakePageBrowser{album: &browse.RichAlbumPage{
			Album:  browse.Item{Kind: browse.ItemAlbum, ID: "1", Title: "Abbey Road", Subtitle: "The Beatles", ImageURL: "art"},
			Notes:  "Notes",
			Tracks: []browse.Item{{Kind: browse.ItemSong, ID: "s1", Title: "Come Together"}},
			Sections: []browse.Section{{
				Title: "More by The Beatles",
				Style: browse.ShelfSquare,
				Items: []browse.Item{{Kind: browse.ItemAlbum, ID: "2", Title: "Let It Be"}},
			}},
		}}
		out := decodePageResult(t, c.pageWith("", fake, "us", "", "album", "1"))
		if out.Kind != "album" || out.Title != "Abbey Road" || out.Subtitle != "The Beatles" || out.Description != "Notes" {
			t.Fatalf("album page = %+v", out)
		}
		if len(out.Sections) != 2 || out.Sections[0].Kind != "tracks" || out.Sections[0].Items[0].ID != "s1" {
			t.Fatalf("album sections = %+v", out.Sections)
		}
	})
	t.Run("playlist", func(t *testing.T) {
		fake := &fakePageBrowser{playlist: &browse.RichPlaylistPage{
			Playlist:    browse.Item{Kind: browse.ItemPlaylist, ID: "pl.1", Title: "Chill", Subtitle: "sub"},
			CuratorName: "Apple Music",
			Description: "Desc",
			Tracks:      []browse.Item{{Kind: browse.ItemSong, ID: "s1", Title: "One"}},
		}}
		out := decodePageResult(t, c.pageWith("", fake, "us", "", "playlist", "pl.1"))
		if out.Kind != "playlist" || out.Subtitle != "Apple Music" || out.Description != "Desc" {
			t.Fatalf("playlist page = %+v", out)
		}
		if len(out.Sections) != 1 || out.Sections[0].Kind != "tracks" {
			t.Fatalf("playlist sections = %+v", out.Sections)
		}
	})
	t.Run("artist", func(t *testing.T) {
		fake := &fakePageBrowser{artist: &browse.RichArtistPage{
			Artist:   browse.Item{Kind: browse.ItemArtist, ID: "9", Title: "The Beatles"},
			Bio:      "Bio",
			TopSongs: []browse.Item{{Kind: browse.ItemSong, ID: "s1", Title: "Hey Jude"}},
			Albums:   []browse.Item{{Kind: browse.ItemAlbum, ID: "2", Title: "Let It Be"}},
		}}
		out := decodePageResult(t, c.pageWith("", fake, "us", "", "artist", "9"))
		if out.Kind != "artist" || out.Title != "The Beatles" || out.Description != "Bio" {
			t.Fatalf("artist page = %+v", out)
		}
		if len(out.Sections) != 2 || out.Sections[1].Title != "Albums" || out.Sections[1].Kind != "square" {
			t.Fatalf("artist sections = %+v", out.Sections)
		}
	})
}

func TestPageWithFailures(t *testing.T) {
	c := newTestCore(t)
	t.Run("recommendation needs a token", func(t *testing.T) {
		fake := &fakePageBrowser{recommendation: samplePage()}
		res := c.pageWith("", fake, "us", "", "recommendation", "rec.1")
		if res.OK || res.Error == nil {
			t.Fatalf("recommendation without token = ok=%v error=%+v, want failure", res.OK, res.Error)
		}
		if len(fake.calls) != 0 {
			t.Fatalf("recommendation called the client without a token: %v", fake.calls)
		}
	})
	t.Run("unknown kind", func(t *testing.T) {
		fake := &fakePageBrowser{}
		res := c.pageWith("", fake, "us", "", "mystery", "1")
		if res.OK || res.Error == nil || !strings.Contains(res.Error.Detail, "page kind mystery") {
			t.Fatalf("unknown kind = ok=%v error=%+v", res.OK, res.Error)
		}
	})
	t.Run("network error", func(t *testing.T) {
		fake := &fakePageBrowser{err: errors.New("offline")}
		res := c.pageWith("", fake, "us", "", "room", "1")
		if res.OK || res.Error == nil || res.Error.Code != CodeUnknown {
			t.Fatalf("network error = ok=%v error=%+v", res.OK, res.Error)
		}
	})
}

func TestStationPageJSON(t *testing.T) {
	info := ampapi.StationInfo{
		ID:         "ra.1",
		Name:       "Apple Music 1",
		Format:     "tracks",
		ArtworkURL: "https://example.test/station.jpg",
	}
	songs := []amsdk.Song{
		{CatalogID: "s1", Title: "One", ArtistName: "A", AlbumName: "Al"},
		{CatalogID: "", LibraryID: ""},
		{CatalogID: "s2", Title: "Two", ArtistName: "B"},
	}
	page := stationPageJSON(info, songs)
	if page.Kind != "station" || page.Title != "Apple Music 1" || page.Subtitle != "tracks" {
		t.Fatalf("station page = %+v", page)
	}
	if page.ImageURL != info.ArtworkURL || page.WideURL != info.ArtworkURL {
		t.Fatalf("station art = %+v", page)
	}
	if len(page.Sections) != 1 || page.Sections[0].Kind != "tracks" {
		t.Fatalf("station sections = %+v", page.Sections)
	}
	items := page.Sections[0].Items
	if len(items) != 2 || items[0].ID != "s1" || items[1].ID != "s2" {
		t.Fatalf("station items = %+v", items)
	}
	if items[0].Kind != "song" || items[0].Title != "One" || items[0].Subtitle != "A" {
		t.Fatalf("station song item = %+v", items[0])
	}
}

func TestToItemCarriesTargetAndSectionsCarryMore(t *testing.T) {
	it := browse.Item{
		Kind:   browse.ItemLink,
		ID:     "l1",
		Title:  "A link",
		URL:    "https://music.apple.com/room",
		Target: &browse.StoreTarget{Kind: browse.TargetRoom, ID: "r.1"},
	}
	item := toItem(it)
	if item.TargetKind != "room" || item.TargetID != "r.1" {
		t.Fatalf("toItem target = %+v", item)
	}
	// A link with no target keeps only its URL; the Kotlin layer routes it.
	plain := toItem(browse.Item{Kind: browse.ItemLink, ID: "l2", Title: "Web", URL: "https://music.apple.com"})
	if plain.TargetKind != "" || plain.URL != "https://music.apple.com" {
		t.Fatalf("plain link = %+v", plain)
	}
	// Empty non-text sections are dropped; text paragraphs survive.
	secs := toSections([]browse.Section{
		{Title: "Empty", Style: browse.ShelfSquare},
		{Title: "About", Style: browse.ShelfText, Subtitle: "Words"},
	})
	if len(secs) != 1 || secs[0].Kind != "text" || secs[0].Subtitle != "Words" {
		t.Fatalf("toSections = %+v", secs)
	}
}
