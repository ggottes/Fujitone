package fujitone

import (
	"encoding/json"
	"os"
	"path/filepath"
	"strings"
)

// hiddenHistoryFile is the on-disk shape of the recent-tracks dismissals.
type hiddenHistoryFile struct {
	Accounts map[string][]string `json:"accounts"`
}

func (c *Core) historyHiddenPath() string {
	return filepath.Join(c.rootDir, "cache", "history_hidden.json")
}

// historyAccountKey maps an empty selector to a stable bucket. The default
// account changes rarely, and hiding a track is a device-local preference, not
// an Apple-side deletion.
func historyAccountKey(accountID string) string {
	id := strings.TrimSpace(accountID)
	if id == "" {
		return "_default"
	}
	return id
}

// loadHistoryHiddenLocked reads the hidden id set once. The caller holds
// c.hiddenMu.
func (c *Core) loadHistoryHiddenLocked() {
	if c.hidden != nil {
		return
	}
	c.hidden = map[string]map[string]bool{}
	data, err := os.ReadFile(c.historyHiddenPath())
	if err != nil {
		return
	}
	var doc hiddenHistoryFile
	if err := json.Unmarshal(data, &doc); err != nil {
		return
	}
	for account, ids := range doc.Accounts {
		set := map[string]bool{}
		for _, id := range ids {
			if id = strings.TrimSpace(id); id != "" {
				set[id] = true
			}
		}
		if len(set) > 0 {
			c.hidden[account] = set
		}
	}
}

func (c *Core) hiddenHistorySet(accountID string) map[string]bool {
	c.hiddenMu.Lock()
	defer c.hiddenMu.Unlock()
	c.loadHistoryHiddenLocked()
	return c.hidden[historyAccountKey(accountID)]
}

// hideRecent marks one recent track as dismissed for the account and persists
// the set. The ID is matched against the song's catalog id, library id and
// feedback token, so either identifier works.
func (c *Core) hideRecent(accountID, id string) error {
	id = strings.TrimSpace(id)
	if id == "" {
		return &Error{Code: CodeSongID, Message: "This song cannot be played."}
	}
	c.hiddenMu.Lock()
	defer c.hiddenMu.Unlock()
	c.loadHistoryHiddenLocked()
	key := historyAccountKey(accountID)
	set := c.hidden[key]
	if set == nil {
		set = map[string]bool{}
		c.hidden[key] = set
	}
	if set[id] {
		return nil
	}
	set[id] = true
	doc := hiddenHistoryFile{Accounts: make(map[string][]string, len(c.hidden))}
	for account, ids := range c.hidden {
		list := make([]string, 0, len(ids))
		for hiddenID := range ids {
			list = append(list, hiddenID)
		}
		doc.Accounts[account] = list
	}
	encoded, err := json.Marshal(doc)
	if err != nil {
		return err
	}
	path := c.historyHiddenPath()
	if err := os.MkdirAll(filepath.Dir(path), 0o700); err != nil {
		return err
	}
	tmp := path + ".tmp"
	if err := os.WriteFile(tmp, encoded, 0o600); err != nil {
		return err
	}
	return os.Rename(tmp, path)
}

// filterHiddenRecent removes songs the user dismissed from the recents list.
func filterHiddenRecent(songs []songJSON, hidden map[string]bool) []songJSON {
	if len(hidden) == 0 {
		return songs
	}
	out := make([]songJSON, 0, len(songs))
	for _, s := range songs {
		if hidden[s.ID] || hidden[s.LibraryID] || hidden[s.FeedbackToken] {
			continue
		}
		out = append(out, s)
	}
	return out
}

// historyRemove is the bridge entry for dismissing one recent track.
func (c *Core) historyRemove(accountID, trackID string) *Result {
	if err := c.hideRecent(accountID, trackID); err != nil {
		return fail(err)
	}
	return ok(struct{}{})
}
