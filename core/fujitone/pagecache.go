package fujitone

import (
	"strings"
	"sync"
	"time"
)

// pageCache is a small in-memory LRU of shaped catalogue pages, keyed by
// account, storefront, kind and id. A fresh entry answers without touching the
// network; an expired one is kept around so a failed refresh can still show
// the last page instead of an error (stale-while-revalidate).
type pageCache struct {
	mu      sync.Mutex
	max     int
	ttl     time.Duration
	entries []pageCacheEntry
	now     func() time.Time
}

type pageCacheEntry struct {
	key  string
	page pageJSON
	at   time.Time
}

func newPageCache(max int, ttl time.Duration) *pageCache {
	if max <= 0 {
		max = 64
	}
	return &pageCache{max: max, ttl: ttl, now: time.Now}
}

func pageCacheKey(accountID, storefront, kind string, parts ...string) string {
	var b strings.Builder
	b.WriteString(strings.TrimSpace(accountID))
	b.WriteByte('|')
	b.WriteString(strings.ToLower(strings.TrimSpace(storefront)))
	b.WriteByte('|')
	b.WriteString(strings.ToLower(strings.TrimSpace(kind)))
	for _, part := range parts {
		b.WriteByte('|')
		b.WriteString(strings.TrimSpace(part))
	}
	return b.String()
}

// get returns the cached page, whether it is still fresh, and whether it was
// found at all. A stale hit is still a hit so callers can fall back to it.
func (c *pageCache) get(key string) (pageJSON, bool, bool) {
	if c == nil {
		return pageJSON{}, false, false
	}
	c.mu.Lock()
	defer c.mu.Unlock()
	for i := range c.entries {
		if c.entries[i].key != key {
			continue
		}
		entry := c.entries[i]
		// Move to the back: most recently used.
		c.entries = append(append(c.entries[:i], c.entries[i+1:]...), entry)
		fresh := c.now().Sub(entry.at) < c.ttl
		return entry.page, fresh, true
	}
	return pageJSON{}, false, false
}

func (c *pageCache) put(key string, page pageJSON) {
	if c == nil {
		return
	}
	c.mu.Lock()
	defer c.mu.Unlock()
	for i := range c.entries {
		if c.entries[i].key == key {
			c.entries[i] = pageCacheEntry{key: key, page: page, at: c.now()}
			return
		}
	}
	if len(c.entries) >= c.max {
		drop := len(c.entries) - c.max + 1
		c.entries = append([]pageCacheEntry(nil), c.entries[drop:]...)
	}
	c.entries = append(c.entries, pageCacheEntry{key: key, page: page, at: c.now()})
}

func (c *pageCache) len() int {
	if c == nil {
		return 0
	}
	c.mu.Lock()
	defer c.mu.Unlock()
	return len(c.entries)
}
