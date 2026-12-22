package fujitone

import (
	"strings"

	"github.com/SyngUp/amcore-hiro-go/ampapi/browse"
	"github.com/SyngUp/amcore-hiro-go/amsdk"
	"github.com/SyngUp/amcore-hiro-go/playback"
)

// The playback resolver keeps a hint store shared with catalog browsing so it
// knows a song's audioTraits and public enhancedHls master URL before the
// first resolve. Without these, a track whose device dispatch does not expose
// an enhanced HLS playlist falls back to AAC even though the catalog lists an
// ALAC lossless rendition. The SDK's own Client keeps this store private, so
// the bridge forwards the catalog observations it already sees into the same
// store its playback sessions use.

func (c *Core) hintStore() *playback.HintStore {
	c.mu.Lock()
	defer c.mu.Unlock()
	if c.hints == nil {
		c.hints = playback.NewHintStore()
	}
	return c.hints
}

func (c *Core) storefrontOf(accountID string) string {
	mgr, err := c.manager()
	if err != nil {
		return ""
	}
	_, info, err := mgr.Account(strings.TrimSpace(accountID))
	if err != nil {
		return ""
	}
	sf := strings.ToLower(strings.TrimSpace(info.Region))
	if sf == "" {
		if t, terr := mgr.MediaUserToken(accountCtx(accountID), "", false); terr == nil {
			sf = strings.ToLower(strings.TrimSpace(t.Region))
		}
	}
	return sf
}

func (c *Core) noteSongHints(sf string, s amsdk.Song) {
	if sf == "" || s.CatalogID == "" || s.Uploaded {
		return
	}
	if !s.Hints.TraitsKnown && !s.Hints.MasterKnown {
		return
	}
	c.hintStore().Note(sf, s.CatalogID, s.Hints)
}

func (c *Core) noteSongsHints(accountID string, songs []amsdk.Song) {
	if len(songs) == 0 {
		return
	}
	sf := c.storefrontOf(accountID)
	if sf == "" {
		return
	}
	for _, s := range songs {
		c.noteSongHints(sf, s)
	}
}

func (c *Core) noteItemHints(sf string, it browse.Item) {
	if sf == "" {
		return
	}
	s, ok := amsdk.BrowseSong(it)
	if !ok {
		return
	}
	c.noteSongHints(sf, s)
}

func (c *Core) noteItemsHints(sf string, items []browse.Item) {
	for _, it := range items {
		c.noteItemHints(sf, it)
	}
}

func (c *Core) noteSectionsHints(sf string, sections []browse.Section) {
	for _, sec := range sections {
		if sec.Seed != nil {
			c.noteItemHints(sf, *sec.Seed)
		}
		c.noteItemsHints(sf, sec.Items)
	}
}

func (c *Core) notePageHints(accountID string, page *browse.Page) {
	if page == nil {
		return
	}
	sf := c.storefrontOf(accountID)
	if sf == "" {
		return
	}
	c.noteSectionsHints(sf, page.Sections)
}
