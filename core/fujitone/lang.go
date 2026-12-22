package fujitone

import (
	"context"
	"strings"
	"time"
)

// languageFetch asks Apple for a storefront's default language tag (e.g.
// "tr-TR" for "tr"). It is a variable so tests can stand in for the network.
var languageFetch = func(c *Core, sf string) (string, error) {
	mgr, err := c.manager()
	if err != nil {
		return "", err
	}
	ctx, cancel := context.WithTimeout(context.Background(), 4*time.Second)
	defer cancel()
	return mgr.AMPClient().StorefrontDefaultLanguage(ctx, sf)
}

// catalogLanguage is the storefront's default language tag for accountID. Every
// Apple catalogue request sends it as `l`, so editorial shelves, charts, search
// landings and playlist names come back in the account country's language
// instead of falling back to the client's en-US default. Empty on failure: the
// request still goes out and Apple picks its own fallback.
func (c *Core) catalogLanguage(accountID string) string {
	return c.languageForStorefront(c.storefrontOf(accountID))
}

// languageForStorefront caches one language tag per storefront for the life of
// the core. A failed lookup is not cached so the next call can retry.
func (c *Core) languageForStorefront(sf string) string {
	sf = strings.ToLower(strings.TrimSpace(sf))
	if sf == "" {
		return ""
	}
	c.langMu.Lock()
	if c.langCache != nil {
		if lang, ok := c.langCache[sf]; ok {
			c.langMu.Unlock()
			return lang
		}
	}
	c.langMu.Unlock()
	lang, err := languageFetch(c, sf)
	if err != nil {
		return ""
	}
	lang = strings.TrimSpace(lang)
	if lang == "" {
		return ""
	}
	c.langMu.Lock()
	if c.langCache == nil {
		c.langCache = map[string]string{}
	}
	c.langCache[sf] = lang
	c.langMu.Unlock()
	return lang
}
