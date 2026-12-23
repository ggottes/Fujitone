package fujitone

import (
	"context"
	"encoding/json"
	"errors"
	"strings"

	"github.com/SyngUp/amcore-hiro-go/playback"
)

// qualityPolicyJSON is the bridge shape of playback.QualityPolicy. Kotlin
// builds it from the active quality policy (Wi-Fi/cellular ask, data-saver
// limits, device decode limits) and Go passes it straight to the resolver.
// Render is an optional PCM-engine hint for how an EC-3/JOC stream should be
// rendered: "binaural", "downmix", "multichannel" or "" (engine default).
type qualityPolicyJSON struct {
	Mode          string `json:"mode,omitempty"`
	MaxSampleRate int    `json:"maxSampleRate,omitempty"`
	MaxBitDepth   int    `json:"maxBitDepth,omitempty"`
	MaxBitRate    int    `json:"maxBitRate,omitempty"`
	Render        string `json:"render,omitempty"`
}

// pcmRender is the PCM engine's rendering request for EC-3/JOC streams.
type pcmRender string

const (
	pcmRenderDefault      pcmRender = ""
	pcmRenderBinaural     pcmRender = "binaural"
	pcmRenderDownmix      pcmRender = "downmix"
	pcmRenderMultichannel pcmRender = "multichannel"
)

func normalizePcmRender(raw string) (pcmRender, error) {
	switch strings.ToLower(strings.TrimSpace(raw)) {
	case "", "default", "auto":
		return pcmRenderDefault, nil
	case "binaural":
		return pcmRenderBinaural, nil
	case "downmix", "stereo":
		return pcmRenderDownmix, nil
	case "multichannel", "surround":
		return pcmRenderMultichannel, nil
	default:
		return "", &Error{
			Code:    CodeQuality,
			Message: "The quality setting is not supported.",
			Detail:  "invalid render mode " + raw,
		}
	}
}

func (p qualityPolicyJSON) toPlayback() (playback.QualityPolicy, error) {
	mode := strings.ToLower(strings.TrimSpace(p.Mode))
	var m playback.QualityMode
	switch mode {
	case "", "quality", "prefer_quality", "preferquality":
		m = playback.PreferQuality
	case "strict":
		m = playback.Strict
	case "stable", "stability", "prefer_stability", "preferstability":
		m = playback.PreferStability
	default:
		return playback.QualityPolicy{}, &Error{
			Code:    CodeQuality,
			Message: "The quality setting is not supported.",
			Detail:  "invalid quality policy mode " + p.Mode,
		}
	}
	if p.MaxSampleRate < 0 || p.MaxBitDepth < 0 || p.MaxBitRate < 0 {
		return playback.QualityPolicy{}, &Error{
			Code:    CodeQuality,
			Message: "The quality setting is not supported.",
			Detail:  "negative quality policy limit",
		}
	}
	return playback.QualityPolicy{
		Mode:          m,
		MaxSampleRate: p.MaxSampleRate,
		MaxBitDepth:   p.MaxBitDepth,
		MaxBitRate:    p.MaxBitRate,
	}, nil
}

func policyToJSON(p playback.QualityPolicy) qualityPolicyJSON {
	return qualityPolicyJSON{
		Mode:          string(p.Mode),
		MaxSampleRate: p.MaxSampleRate,
		MaxBitDepth:   p.MaxBitDepth,
		MaxBitRate:    p.MaxBitRate,
	}
}

func parseQualityPolicy(raw string) (playback.QualityPolicy, error) {
	p, _, err := parseQualityPolicyWithRender(raw)
	return p, err
}

func parseQualityPolicyWithRender(raw string) (playback.QualityPolicy, pcmRender, error) {
	raw = strings.TrimSpace(raw)
	if raw == "" || raw == "null" || raw == "{}" {
		return playback.QualityPolicy{}, pcmRenderDefault, nil
	}
	var p qualityPolicyJSON
	if err := json.Unmarshal([]byte(raw), &p); err != nil {
		return playback.QualityPolicy{}, "", &Error{
			Code:    CodeQuality,
			Message: "The quality setting is not supported.",
			Detail:  "quality policy: " + err.Error(),
		}
	}
	policy, err := p.toPlayback()
	if err != nil {
		return playback.QualityPolicy{}, "", err
	}
	render, err := normalizePcmRender(p.Render)
	if err != nil {
		return playback.QualityPolicy{}, "", err
	}
	return policy, render, nil
}

// errQualityCode reports whether the resolver rejected the ask or the policy
// itself (unsupported quality, invalid policy or unsatisfied strict limit).
func errQualityCode(err error) bool {
	if err == nil {
		return false
	}
	if errors.Is(err, playback.ErrQualityUnavailable) {
		return true
	}
	d := playback.Diagnose(err)
	return d.Code == "quality" || d.Code == "unsupported"
}

// resolvePlaybackPolicy resolves trackID under an explicit quality policy.
func (c *Core) resolvePlaybackPolicy(ctx context.Context, accountID, trackID, quality string, policy playback.QualityPolicy) (*playback.Stream, error) {
	s, err := c.playbackSession(accountID)
	if err != nil {
		return nil, err
	}
	return s.Resolve(ctx, streamRequestPolicy(trackID, quality, policy))
}

func (c *Core) resolvePolicyArgs(accountID, trackID, quality string, policy playback.QualityPolicy) *Result {
	id := trimSpace(trackID)
	if id == "" {
		return fail(&Error{Code: CodeSongID, Message: "This song cannot be played."})
	}
	q := trimSpace(quality)
	st, err := c.resolvePlaybackPolicy(accountCtx(accountID), accountID, id, q, policy)
	if err != nil {
		return fail(err)
	}
	if st == nil {
		return fail(&Error{Code: CodePlayback, Message: "Could not resolve this song.", Detail: "empty stream"})
	}
	return ok(toStreamJSONPolicy(st, id, string(playback.KindCatalog), q, policy))
}
