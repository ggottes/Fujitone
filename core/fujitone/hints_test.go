package fujitone

import (
	"testing"

	"github.com/SyngUp/amcore-hiro-go/amsdk"
	"github.com/SyngUp/amcore-hiro-go/playback"
)

func TestNoteSongHintsStoresCatalogTraitsAndMaster(t *testing.T) {
	c := &Core{}
	c.noteSongHints("us", amsdk.Song{
		CatalogID: "123",
		Hints: playback.AudioHints{
			TraitsKnown: true,
			Traits:      []string{"lossless", "atmos"},
			MasterKnown: true,
			MasterURL:   "https://audio.apple.com/master.m3u8",
		},
	})
	h, ok := c.hints.Lookup("us", "123")
	if !ok {
		t.Fatal("hints were not stored")
	}
	if !h.TraitsKnown || len(h.Traits) != 2 || h.Traits[0] != "lossless" {
		t.Fatalf("unexpected traits: %+v", h)
	}
	if !h.MasterKnown || h.MasterURL != "https://audio.apple.com/master.m3u8" {
		t.Fatalf("unexpected master: %+v", h)
	}
}

func TestNoteSongHintsIgnoresUploadsAndLibraryOnlySongs(t *testing.T) {
	c := &Core{}
	c.noteSongHints("us", amsdk.Song{
		LibraryID: "i.ABC",
		Uploaded:  true,
		Hints:     playback.AudioHints{TraitsKnown: true, Traits: []string{"lossless"}},
	})
	c.noteSongHints("us", amsdk.Song{
		LibraryID: "i.DEF",
		Hints:     playback.AudioHints{TraitsKnown: true, Traits: []string{"lossless"}},
	})
	if c.hints != nil {
		t.Fatal("uploads or library-only songs stored a hint")
	}
}
