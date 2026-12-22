package fujitone

import "testing"

func TestLanguageForStorefrontCachesAndFallsBack(t *testing.T) {
	orig := languageFetch
	defer func() { languageFetch = orig }()
	calls := 0
	languageFetch = func(c *Core, sf string) (string, error) {
		calls++
		if sf == "tr" {
			return "tr-TR", nil
		}
		return "", nil
	}
	c := &Core{}
	if got := c.languageForStorefront("TR"); got != "tr-TR" {
		t.Fatalf("languageForStorefront(TR) = %q, want tr-TR", got)
	}
	if got := c.languageForStorefront("tr"); got != "tr-TR" {
		t.Fatalf("cached languageForStorefront(tr) = %q, want tr-TR", got)
	}
	if calls != 1 {
		t.Fatalf("languageFetch calls = %d, want 1 (cached by storefront)", calls)
	}
	// A storefront with no default language, or a blank storefront, yields "".
	if got := c.languageForStorefront("xx"); got != "" {
		t.Fatalf("languageForStorefront(xx) = %q, want empty", got)
	}
	if got := c.languageForStorefront(""); got != "" {
		t.Fatalf("languageForStorefront(empty) = %q, want empty", got)
	}
}

func TestLanguageForStorefrontDoesNotCacheFailures(t *testing.T) {
	orig := languageFetch
	defer func() { languageFetch = orig }()
	calls := 0
	languageFetch = func(c *Core, sf string) (string, error) {
		calls++
		if calls == 1 {
			return "", errTestLanguage
		}
		return "de-DE", nil
	}
	c := &Core{}
	if got := c.languageForStorefront("de"); got != "" {
		t.Fatalf("failed lookup = %q, want empty", got)
	}
	if got := c.languageForStorefront("de"); got != "de-DE" {
		t.Fatalf("retry = %q, want de-DE", got)
	}
	if calls != 2 {
		t.Fatalf("languageFetch calls = %d, want 2", calls)
	}
}

var errTestLanguage = testError("storefront unavailable")

type testError string

func (e testError) Error() string { return string(e) }
