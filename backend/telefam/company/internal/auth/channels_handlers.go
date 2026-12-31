package auth

import (
	"crypto/rand"
	"crypto/sha256"
	"encoding/base64"
	"encoding/hex"
	"encoding/json"
	"net/http"
	"regexp"
	"strings"
	"time"
	"unicode/utf8"

	"telefam.company/backend/internal/sanitizer"
	"telefam.company/backend/internal/security"
)

var channelUsernameRegex = regexp.MustCompile(`^[a-z][a-z0-9_]{4,31}$`)

var reservedChannelUsernames = map[string]struct{}{
	"admin":         {},
	"administrator": {},
	"support":       {},
	"telefam":       {},
	"official":      {},
	"security":      {},
	"settings":      {},
	"notifications": {},
	"explore":       {},
	"discover":      {},
	"channels":      {},
	"channel":       {},
	"chats":         {},
	"login":         {},
	"signup":        {},
	"profile":       {},
	"stars":         {},
	"billing":       {},
	"payments":      {},
	"system":        {},
	"helpdesk":      {},
	"moderator":     {},
	"verified":      {},
	"privacy":       {},
	"terms":         {},
}

type StoredChannel struct {
	ChannelID     string
	OwnerUserID   string
	Name          string
	Username      string
	Description   string
	AvatarMediaID string
	Visibility    string // "public" | "private"
	InviteEnabled bool
	MemberCount   int
	ClientOpID    string
	CreatedAtMs   int64
	UpdatedAtMs   int64
}

type StoredChannelInvite struct {
	InviteID   string
	ChannelID  string
	TokenHash  string
	CreatedBy  string
	IsRevoked  bool
	CreatedAtMs int64
}

type ChannelDTO struct {
	ChannelID     string `json:"channel_id"`
	OwnerUserID   string `json:"owner_user_id"`
	Name          string `json:"name"`
	Username      string `json:"username"`
	HandleURL     string `json:"handle_url"`
	Description   string `json:"description"`
	AvatarMediaID string `json:"avatar_media_id,omitempty"`
	AvatarURL     string `json:"avatar_url,omitempty"`
	Visibility    string `json:"visibility"`
	InviteEnabled bool   `json:"invite_enabled"`
	InviteLink    string `json:"invite_link,omitempty"`
	MemberCount   int    `json:"member_count"`
	CreatedAtMs   int64  `json:"created_at_ms"`
}

type CreateChannelRequest struct {
	ClientOpID    string `json:"client_op_id"`
	Name          string `json:"name"`
	Username      string `json:"username"`
	Description   string `json:"description"`
	AvatarMediaID string `json:"avatar_media_id"`
	Visibility    string `json:"visibility"` // "public" | "private"
	InviteEnabled bool   `json:"invite_enabled"`
}

type ChannelUsernameCheckResponse struct {
	Success   bool   `json:"success"`
	Username  string `json:"username"`
	Available bool   `json:"available"`
	Reason    string `json:"reason,omitempty"` // "" | "invalid_format" | "reserved" | "taken"
}

type CreateChannelResponse struct {
	Success bool        `json:"success"`
	Channel *ChannelDTO `json:"channel,omitempty"`
}

func normalizeAndValidateChannelUsername(raw string) (string, string) {
	u := strings.ToLower(strings.TrimPrefix(strings.TrimSpace(raw), "@"))
	if !channelUsernameRegex.MatchString(u) {
		return u, "invalid_format"
	}
	if strings.Contains(u, "__") || strings.HasSuffix(u, "_") {
		return u, "invalid_format"
	}
	if _, reserved := reservedChannelUsernames[u]; reserved {
		return u, "reserved"
	}
	return u, ""
}

func generateChannelID(prefix string) string {
	b := make([]byte, 12)
	_, _ = rand.Read(b)
	return prefix + "_" + hex.EncodeToString(b)
}

func generateChannelInviteToken() (raw string, hashHex string) {
	b := make([]byte, 16) // 128-bit CSPRNG token
	_, _ = rand.Read(b)
	raw = base64.RawURLEncoding.EncodeToString(b)
	sum := sha256.Sum256([]byte(raw))
	hashHex = hex.EncodeToString(sum[:])
	return raw, hashHex
}

func (h *Handler) channelToDTO(ch StoredChannel, rawInviteLink string) *ChannelDTO {
	avatarURL := ""
	if ch.AvatarMediaID != "" {
		avatarURL = "/v1/media/avatar/" + ch.AvatarMediaID
	}
	return &ChannelDTO{
		ChannelID:     ch.ChannelID,
		OwnerUserID:   ch.OwnerUserID,
		Name:          ch.Name,
		Username:      ch.Username,
		HandleURL:     "t.me/" + ch.Username,
		Description:   ch.Description,
		AvatarMediaID: ch.AvatarMediaID,
		AvatarURL:     avatarURL,
		Visibility:    ch.Visibility,
		InviteEnabled: ch.InviteEnabled,
		InviteLink:    rawInviteLink,
		MemberCount:   ch.MemberCount,
		CreatedAtMs:   ch.CreatedAtMs,
	}
}

func (h *Handler) handleCheckChannelUsername(w http.ResponseWriter, r *http.Request) {
	claims, deviceFP, ipFP, ok := h.requireAuth(w, r)
	if !ok {
		return
	}
	if h.limiter != nil && !h.limiter.Allow("ch_uname:"+claims.UserID+":"+ipFP, 45, time.Minute) {
		h.audit.Record(claims.UserID, "channel_username_rate_limited", deviceFP, ipFP, nil)
		sanitizer.WriteSanitizedError(w, http.StatusTooManyRequests, "channel_username_rl", nil, "Too many checks. Try again shortly.")
		return
	}

	username, invalidReason := normalizeAndValidateChannelUsername(r.URL.Query().Get("u"))
	if invalidReason != "" {
		writeJSON(w, http.StatusOK, ChannelUsernameCheckResponse{
			Success:   true,
			Username:  username,
			Available: false,
			Reason:    invalidReason,
		})
		return
	}

	h.mu.Lock()
	_, takenByChannel := h.channelUsernames[username]
	_, takenByUser := h.usernames[username]
	h.mu.Unlock()

	if takenByChannel || takenByUser {
		writeJSON(w, http.StatusOK, ChannelUsernameCheckResponse{
			Success:   true,
			Username:  username,
			Available: false,
			Reason:    "taken",
		})
		return
	}

	writeJSON(w, http.StatusOK, ChannelUsernameCheckResponse{
		Success:   true,
		Username:  username,
		Available: true,
	})
}

func (h *Handler) handleCreateChannel(w http.ResponseWriter, r *http.Request) {
	claims, deviceFP, ipFP, ok := h.requireAuth(w, r)
	if !ok {
		return
	}
	if h.limiter != nil && !h.limiter.Allow("ch_create:"+claims.UserID+":"+deviceFP, 10, time.Hour) {
		h.audit.Record(claims.UserID, "channel_create_rate_limited", deviceFP, ipFP, nil)
		sanitizer.WriteSanitizedError(w, http.StatusTooManyRequests, "channel_create_rl", nil, "Channel limit reached. Try again later.")
		return
	}

	var req CreateChannelRequest
	dec := json.NewDecoder(http.MaxBytesReader(w, r.Body, 16*1024))
	dec.DisallowUnknownFields()
	if err := dec.Decode(&req); err != nil {
		sanitizer.WriteSanitizedError(w, http.StatusBadRequest, "channel_decode", err, sanitizer.GenericErrorMessage)
		return
	}

	name := security.SanitizeText(req.Name, 80, false)
	if name == "" || utf8.RuneCountInString(name) > 80 {
		sanitizer.WriteSanitizedError(w, http.StatusBadRequest, "channel_name_invalid", nil, "Channel name must be 1 to 80 characters.")
		return
	}

	username, invalidReason := normalizeAndValidateChannelUsername(req.Username)
	switch invalidReason {
	case "invalid_format":
		sanitizer.WriteSanitizedError(w, http.StatusBadRequest, "channel_username_invalid", nil, "Use 5-32 lowercase letters, numbers, or underscores.")
		return
	case "reserved":
		sanitizer.WriteSanitizedError(w, http.StatusBadRequest, "channel_username_reserved", nil, "This username is reserved.")
		return
	}

	description := security.SanitizeText(req.Description, 255, true)
	if utf8.RuneCountInString(description) > 255 {
		sanitizer.WriteSanitizedError(w, http.StatusBadRequest, "channel_desc_invalid", nil, "Description cannot exceed 255 characters.")
		return
	}

	visibility := strings.ToLower(strings.TrimSpace(req.Visibility))
	if visibility == "" {
		visibility = "public"
	}
	if visibility != "public" && visibility != "private" {
		sanitizer.WriteSanitizedError(w, http.StatusBadRequest, "channel_visibility_invalid", nil, "Choose public or private channel.")
		return
	}

	inviteEnabled := req.InviteEnabled
	if visibility == "private" {
		inviteEnabled = true
	}

	clientOpID := security.SanitizeText(req.ClientOpID, 64, false)
	avatarMediaID := security.SanitizeText(req.AvatarMediaID, 64, false)

	nowMs := time.Now().UnixMilli()
	var created StoredChannel
	var rawInviteLink string

	h.mu.Lock()
	if clientOpID != "" {
		idemKey := claims.UserID + "|" + clientOpID
		if existingID, found := h.channelIdempotency[idemKey]; found {
			if existing, okExist := h.channels[existingID]; okExist && existing.OwnerUserID == claims.UserID {
				h.mu.Unlock()
				writeJSON(w, http.StatusOK, CreateChannelResponse{
					Success: true,
					Channel: h.channelToDTO(existing, ""),
				})
				return
			}
		}
	}

	if avatarMediaID != "" {
		meta, exists := h.mediaMeta[avatarMediaID]
		owner, hasOwner := h.mediaOwners[avatarMediaID]
		if !exists || meta == nil || !hasOwner || owner != claims.UserID {
			h.mu.Unlock()
			sanitizer.WriteSanitizedError(w, http.StatusForbidden, "channel_avatar_forbidden", nil, "Uploaded photo could not be verified.")
			return
		}
	}

	if _, takenByChannel := h.channelUsernames[username]; takenByChannel {
		h.mu.Unlock()
		sanitizer.WriteSanitizedError(w, http.StatusConflict, "channel_username_taken", nil, "Username is already taken.")
		return
	}
	if _, takenByUser := h.usernames[username]; takenByUser {
		h.mu.Unlock()
		sanitizer.WriteSanitizedError(w, http.StatusConflict, "channel_username_taken", nil, "Username is already taken.")
		return
	}

	channelID := generateChannelID("ch")
	created = StoredChannel{
		ChannelID:     channelID,
		OwnerUserID:   claims.UserID,
		Name:          name,
		Username:      username,
		Description:   description,
		AvatarMediaID: avatarMediaID,
		Visibility:    visibility,
		InviteEnabled: inviteEnabled,
		MemberCount:   1,
		ClientOpID:    clientOpID,
		CreatedAtMs:   nowMs,
		UpdatedAtMs:   nowMs,
	}

	h.channels[channelID] = created
	h.channelUsernames[username] = channelID
	if h.channelMembers[channelID] == nil {
		h.channelMembers[channelID] = make(map[string]string)
	}
	h.channelMembers[channelID][claims.UserID] = "owner"
	h.seedChannelCreatedMessageLocked(channelID, claims.UserID, nowMs)
	if clientOpID != "" {
		h.channelIdempotency[claims.UserID+"|"+clientOpID] = channelID
	}

	if inviteEnabled {
		rawToken, tokenHash := generateChannelInviteToken()
		invID := generateChannelID("chinv")
		h.channelInvites[invID] = StoredChannelInvite{
			InviteID:    invID,
			ChannelID:   channelID,
			TokenHash:   tokenHash,
			CreatedBy:   claims.UserID,
			IsRevoked:   false,
			CreatedAtMs: nowMs,
		}
		rawInviteLink = "t.me/+" + rawToken
	}
	h.mu.Unlock()

	h.audit.Record(claims.UserID, "channel_created", deviceFP, ipFP, map[string]string{
		"channel_id": channelID,
		"username":   username,
		"visibility": visibility,
		"has_invite": boolToStr(inviteEnabled),
		"has_avatar": boolToStr(avatarMediaID != ""),
	})

	writeJSON(w, http.StatusCreated, CreateChannelResponse{
		Success: true,
		Channel: h.channelToDTO(created, rawInviteLink),
	})
}

func (h *Handler) handleListMyChannels(w http.ResponseWriter, r *http.Request) {
	claims, _, _, ok := h.requireAuth(w, r)
	if !ok {
		return
	}
	out := make([]*ChannelDTO, 0)
	h.mu.Lock()
	for id, ch := range h.channels {
		if ch.OwnerUserID == claims.UserID {
			out = append(out, h.channelToDTO(ch, ""))
			continue
		}
		if members := h.channelMembers[id]; members != nil {
			if _, isMember := members[claims.UserID]; isMember {
				out = append(out, h.channelToDTO(ch, ""))
			}
		}
	}
	h.mu.Unlock()
	writeJSON(w, http.StatusOK, map[string]any{
		"success":  true,
		"channels": out,
	})
}

func boolToStr(v bool) string {
	if v {
		return "true"
	}
	return "false"
}
