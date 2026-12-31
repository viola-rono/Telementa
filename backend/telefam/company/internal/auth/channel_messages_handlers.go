package auth

import (
	"encoding/json"
	"net/http"
	"sort"
	"strconv"
	"strings"
	"time"
	"unicode/utf8"

	"telefam.company/backend/internal/sanitizer"
	"telefam.company/backend/internal/security"
)

type StoredChannelMessage struct {
	MessageID       string
	ChannelID       string
	SenderUserID    string
	SenderName      string
	SenderAvatarURL string
	ClientOpID      string
	MessageType     string // system | text | gif | sticker | clip | voice | voice_once
	BodyText        string
	MediaURL        string
	MediaID         string
	VoiceDurationMs int64
	ViewOnceTTLSec  int
	DeliveryStatus  string // delivered (default on server commit)
	ViewCount       int
	CreatedAtMs     int64
}

type ChannelMessageDTO struct {
	MessageID       string `json:"message_id"`
	ChannelID       string `json:"channel_id"`
	SenderUserID    string `json:"sender_user_id"`
	SenderName      string `json:"sender_name,omitempty"`
	SenderAvatarURL string `json:"sender_avatar_url,omitempty"`
	ClientOpID      string `json:"client_op_id,omitempty"`
	MessageType     string `json:"message_type"`
	BodyText        string `json:"body_text"`
	MediaURL        string `json:"media_url,omitempty"`
	MediaID         string `json:"media_id,omitempty"`
	VoiceDurationMs int64  `json:"voice_duration_ms,omitempty"`
	ViewOnceTTLSec  int    `json:"view_once_ttl_sec,omitempty"`
	DeliveryStatus  string `json:"delivery_status"`
	ViewCount       int    `json:"view_count"`
	CreatedAtMs     int64  `json:"created_at_ms"`
}

type ChannelDetailDTO struct {
	ChannelID     string `json:"channel_id"`
	OwnerUserID   string `json:"owner_user_id"`
	Name          string `json:"name"`
	Username      string `json:"username"`
	HandleURL     string `json:"handle_url"`
	Description   string `json:"description"`
	AvatarURL     string `json:"avatar_url,omitempty"`
	Visibility    string `json:"visibility"`
	MemberCount   int    `json:"member_count"`
	IsJoined      bool   `json:"is_joined"`
	IsMuted       bool   `json:"is_muted"`
	UserRole      string `json:"user_role,omitempty"`
	CreatedAtMs   int64  `json:"created_at_ms"`
}

type SendChannelMessageRequest struct {
	ClientOpID      string `json:"client_op_id"`
	MessageType     string `json:"message_type"`
	BodyText        string `json:"body_text"`
	MediaURL        string `json:"media_url"`
	MediaID         string `json:"media_id"`
	VoiceDurationMs int64  `json:"voice_duration_ms"`
	ViewOnceTTLSec  int    `json:"view_once_ttl_sec"`
}

type ChannelMuteRequest struct {
	IsMuted bool `json:"is_muted"`
}

type ChannelViewsBatchRequest struct {
	MessageIDs []string `json:"message_ids"`
}

var validChannelMessageTypes = map[string]struct{}{
	"text":       {},
	"gif":        {},
	"sticker":    {},
	"clip":       {},
	"voice":      {},
	"voice_once": {},
}

func (h *Handler) seedChannelCreatedMessageLocked(channelID, ownerUserID string, nowMs int64) {
	if len(h.channelMessages[channelID]) > 0 {
		return
	}
	msg := StoredChannelMessage{
		MessageID:      generateChannelID("chm"),
		ChannelID:      channelID,
		SenderUserID:   ownerUserID,
		SenderName:     "System",
		MessageType:    "system",
		BodyText:       "Channel created",
		DeliveryStatus: "delivered",
		ViewCount:      1,
		CreatedAtMs:    nowMs,
	}
	h.channelMessages[channelID] = []StoredChannelMessage{msg}
}

func (h *Handler) channelMessageToDTO(m StoredChannelMessage) ChannelMessageDTO {
	return ChannelMessageDTO{
		MessageID:       m.MessageID,
		ChannelID:       m.ChannelID,
		SenderUserID:    m.SenderUserID,
		SenderName:      m.SenderName,
		SenderAvatarURL: m.SenderAvatarURL,
		ClientOpID:      m.ClientOpID,
		MessageType:     m.MessageType,
		BodyText:        m.BodyText,
		MediaURL:        m.MediaURL,
		MediaID:         m.MediaID,
		VoiceDurationMs: m.VoiceDurationMs,
		ViewOnceTTLSec:  m.ViewOnceTTLSec,
		DeliveryStatus:  m.DeliveryStatus,
		ViewCount:       m.ViewCount,
		CreatedAtMs:     m.CreatedAtMs,
	}
}

func (h *Handler) canReadChannelLocked(ch StoredChannel, userID string) bool {
	if ch.Visibility == "public" || ch.OwnerUserID == userID {
		return true
	}
	if members := h.channelMembers[ch.ChannelID]; members != nil {
		if _, ok := members[userID]; ok {
			return true
		}
	}
	return false
}

func (h *Handler) handleGetChannelDetail(w http.ResponseWriter, r *http.Request) {
	claims, _, _, ok := h.requireAuth(w, r)
	if !ok {
		return
	}
	channelID := strings.TrimSpace(r.PathValue("id"))
	if channelID == "" {
		sanitizer.WriteSanitizedError(w, http.StatusBadRequest, "channel_id_missing", nil, sanitizer.GenericErrorMessage)
		return
	}

	h.mu.Lock()
	ch, exists := h.channels[channelID]
	if !exists || !h.canReadChannelLocked(ch, claims.UserID) {
		h.mu.Unlock()
		sanitizer.WriteSanitizedError(w, http.StatusNotFound, "channel_not_found", nil, "Channel not found.")
		return
	}
	role := ""
	if members := h.channelMembers[channelID]; members != nil {
		role = members[claims.UserID]
	}
	isMuted := false
	if mutedMap := h.channelMuted[channelID]; mutedMap != nil {
		isMuted = mutedMap[claims.UserID]
	}
	h.mu.Unlock()

	avatarURL := ""
	if ch.AvatarMediaID != "" {
		avatarURL = "/v1/media/avatar/" + ch.AvatarMediaID
	}
	writeJSON(w, http.StatusOK, map[string]any{
		"success": true,
		"channel": ChannelDetailDTO{
			ChannelID:   ch.ChannelID,
			OwnerUserID: ch.OwnerUserID,
			Name:        ch.Name,
			Username:    ch.Username,
			HandleURL:   "t.me/" + ch.Username,
			Description: ch.Description,
			AvatarURL:   avatarURL,
			Visibility:  ch.Visibility,
			MemberCount: ch.MemberCount,
			IsJoined:    role != "",
			IsMuted:     isMuted,
			UserRole:    role,
			CreatedAtMs: ch.CreatedAtMs,
		},
	})
}

func (h *Handler) handleJoinChannel(w http.ResponseWriter, r *http.Request) {
	claims, deviceFP, ipFP, ok := h.requireAuth(w, r)
	if !ok {
		return
	}
	channelID := strings.TrimSpace(r.PathValue("id"))
	if channelID == "" {
		sanitizer.WriteSanitizedError(w, http.StatusBadRequest, "channel_id_missing", nil, sanitizer.GenericErrorMessage)
		return
	}

	h.mu.Lock()
	ch, exists := h.channels[channelID]
	if !exists {
		h.mu.Unlock()
		sanitizer.WriteSanitizedError(w, http.StatusNotFound, "channel_not_found", nil, "Channel not found.")
		return
	}
	if h.channelMembers[channelID] == nil {
		h.channelMembers[channelID] = make(map[string]string)
	}
	existingRole := h.channelMembers[channelID][claims.UserID]
	if existingRole == "" {
		if ch.Visibility == "private" && ch.OwnerUserID != claims.UserID {
			h.mu.Unlock()
			sanitizer.WriteSanitizedError(w, http.StatusForbidden, "channel_invite_required", nil, "Invite link required to join.")
			return
		}
		h.channelMembers[channelID][claims.UserID] = "subscriber"
		ch.MemberCount = len(h.channelMembers[channelID])
		ch.UpdatedAtMs = time.Now().UnixMilli()
		h.channels[channelID] = ch
		existingRole = "subscriber"
	}
	memberCount := ch.MemberCount
	isMuted := h.channelMuted[channelID] != nil && h.channelMuted[channelID][claims.UserID]
	h.mu.Unlock()

	h.audit.Record(claims.UserID, "channel_joined", deviceFP, ipFP, map[string]string{
		"channel_id": channelID,
	})

	writeJSON(w, http.StatusOK, map[string]any{
		"success":      true,
		"is_joined":    true,
		"is_muted":     isMuted,
		"user_role":    existingRole,
		"member_count": memberCount,
	})
}

func (h *Handler) handleSetChannelMute(w http.ResponseWriter, r *http.Request) {
	claims, _, _, ok := h.requireAuth(w, r)
	if !ok {
		return
	}
	channelID := strings.TrimSpace(r.PathValue("id"))
	var req ChannelMuteRequest
	dec := json.NewDecoder(http.MaxBytesReader(w, r.Body, 4*1024))
	dec.DisallowUnknownFields()
	if err := dec.Decode(&req); err != nil {
		sanitizer.WriteSanitizedError(w, http.StatusBadRequest, "channel_mute_decode", err, sanitizer.GenericErrorMessage)
		return
	}

	h.mu.Lock()
	members := h.channelMembers[channelID]
	if members == nil || members[claims.UserID] == "" {
		h.mu.Unlock()
		sanitizer.WriteSanitizedError(w, http.StatusForbidden, "channel_not_member", nil, "Join the channel first.")
		return
	}
	if h.channelMuted[channelID] == nil {
		h.channelMuted[channelID] = make(map[string]bool)
	}
	h.channelMuted[channelID][claims.UserID] = req.IsMuted
	h.mu.Unlock()

	writeJSON(w, http.StatusOK, map[string]any{
		"success":  true,
		"is_muted": req.IsMuted,
	})
}

func (h *Handler) handleListChannelMessages(w http.ResponseWriter, r *http.Request) {
	claims, _, _, ok := h.requireAuth(w, r)
	if !ok {
		return
	}
	channelID := strings.TrimSpace(r.PathValue("id"))
	limit := 30
	if rawLim := strings.TrimSpace(r.URL.Query().Get("limit")); rawLim != "" {
		if n, err := strconv.Atoi(rawLim); err == nil && n >= 1 && n <= 80 {
			limit = n
		}
	}
	var beforeMs int64
	if rawBefore := strings.TrimSpace(r.URL.Query().Get("before")); rawBefore != "" {
		beforeMs, _ = strconv.ParseInt(rawBefore, 10, 64)
	}

	h.mu.Lock()
	ch, exists := h.channels[channelID]
	if !exists || !h.canReadChannelLocked(ch, claims.UserID) {
		h.mu.Unlock()
		sanitizer.WriteSanitizedError(w, http.StatusNotFound, "channel_not_found", nil, "Channel not found.")
		return
	}
	h.seedChannelCreatedMessageLocked(channelID, ch.OwnerUserID, ch.CreatedAtMs)
	all := append([]StoredChannelMessage(nil), h.channelMessages[channelID]...)
	h.mu.Unlock()

	// Sort newest-first to paginate cleanly with beforeMs cursor
	sort.Slice(all, func(i, j int) bool {
		if all[i].CreatedAtMs != all[j].CreatedAtMs {
			return all[i].CreatedAtMs > all[j].CreatedAtMs
		}
		return all[i].MessageID > all[j].MessageID
	})

	filtered := make([]StoredChannelMessage, 0, len(all))
	for _, m := range all {
		if beforeMs > 0 && m.CreatedAtMs >= beforeMs {
			continue
		}
		filtered = append(filtered, m)
	}

	hasMore := len(filtered) > limit
	if hasMore {
		filtered = filtered[:limit]
	}

	// Return chronological order (oldest -> newest) for direct rendering
	items := make([]ChannelMessageDTO, len(filtered))
	for i := range filtered {
		items[len(filtered)-1-i] = h.channelMessageToDTO(filtered[i])
	}

	writeJSON(w, http.StatusOK, map[string]any{
		"success":       true,
		"messages":      items,
		"has_more":      hasMore,
		"server_time_ms": time.Now().UnixMilli(),
	})
}

func (h *Handler) handleSendChannelMessage(w http.ResponseWriter, r *http.Request) {
	claims, deviceFP, ipFP, ok := h.requireAuth(w, r)
	if !ok {
		return
	}
	channelID := strings.TrimSpace(r.PathValue("id"))
	if h.limiter != nil && !h.limiter.Allow("ch_msg:"+claims.UserID+":"+deviceFP, 60, time.Minute) {
		h.audit.Record(claims.UserID, "channel_msg_rate_limited", deviceFP, ipFP, nil)
		sanitizer.WriteSanitizedError(w, http.StatusTooManyRequests, "channel_msg_rl", nil, "Slow down and try again.")
		return
	}

	var req SendChannelMessageRequest
	dec := json.NewDecoder(http.MaxBytesReader(w, r.Body, 24*1024))
	dec.DisallowUnknownFields()
	if err := dec.Decode(&req); err != nil {
		sanitizer.WriteSanitizedError(w, http.StatusBadRequest, "channel_msg_decode", err, sanitizer.GenericErrorMessage)
		return
	}

	msgType := strings.ToLower(strings.TrimSpace(req.MessageType))
	if msgType == "" {
		msgType = "text"
	}
	if _, valid := validChannelMessageTypes[msgType]; !valid {
		sanitizer.WriteSanitizedError(w, http.StatusBadRequest, "channel_msg_type", nil, "Unsupported message type.")
		return
	}

	bodyText := security.SanitizeText(req.BodyText, 4000, true)
	mediaURL := security.SanitizeText(req.MediaURL, 1024, false)
	mediaID := security.SanitizeText(req.MediaID, 96, false)
	if mediaURL != "" && !strings.HasPrefix(mediaURL, "https://") && !strings.HasPrefix(mediaURL, "/") {
		sanitizer.WriteSanitizedError(w, http.StatusBadRequest, "channel_media_url", nil, "Invalid media URL.")
		return
	}
	if msgType == "text" && bodyText == "" {
		sanitizer.WriteSanitizedError(w, http.StatusBadRequest, "channel_msg_empty", nil, "Message cannot be empty.")
		return
	}
	if utf8.RuneCountInString(bodyText) > 4000 {
		sanitizer.WriteSanitizedError(w, http.StatusBadRequest, "channel_msg_len", nil, "Message is too long.")
		return
	}
	ttl := req.ViewOnceTTLSec
	if ttl < 0 || ttl > 60 {
		ttl = 0
	}
	dur := req.VoiceDurationMs
	if dur < 0 {
		dur = 0
	}
	clientOpID := security.SanitizeText(req.ClientOpID, 64, false)
	nowMs := time.Now().UnixMilli()

	h.mu.Lock()
	ch, exists := h.channels[channelID]
	if !exists {
		h.mu.Unlock()
		sanitizer.WriteSanitizedError(w, http.StatusNotFound, "channel_not_found", nil, "Channel not found.")
		return
	}
	members := h.channelMembers[channelID]
	if members == nil || members[claims.UserID] == "" {
		h.mu.Unlock()
		sanitizer.WriteSanitizedError(w, http.StatusForbidden, "channel_join_required", nil, "Join the channel to send messages.")
		return
	}
	h.seedChannelCreatedMessageLocked(channelID, ch.OwnerUserID, ch.CreatedAtMs)

	// Idempotent deduplication per sender
	if clientOpID != "" {
		for _, prev := range h.channelMessages[channelID] {
			if prev.SenderUserID == claims.UserID && prev.ClientOpID == clientOpID {
				h.mu.Unlock()
				writeJSON(w, http.StatusOK, map[string]any{
					"success": true,
					"message": h.channelMessageToDTO(prev),
				})
				return
			}
		}
	}

	senderName := ""
	senderAvatar := ""
	if p, hasProf := h.profiles[claims.UserID]; hasProf {
		senderName = p.FullName
		if senderName == "" {
			senderName = p.Username
		}
		if p.AvatarMediaID != "" {
			senderAvatar = "/v1/media/avatar/" + p.AvatarMediaID
		}
	}

	msg := StoredChannelMessage{
		MessageID:       generateChannelID("chm"),
		ChannelID:       channelID,
		SenderUserID:    claims.UserID,
		SenderName:      senderName,
		SenderAvatarURL: senderAvatar,
		ClientOpID:      clientOpID,
		MessageType:     msgType,
		BodyText:        bodyText,
		MediaURL:        mediaURL,
		MediaID:         mediaID,
		VoiceDurationMs: dur,
		ViewOnceTTLSec:  ttl,
		DeliveryStatus:  "delivered", // Default to double tick immediately upon server commit
		ViewCount:       1,
		CreatedAtMs:     nowMs,
	}
	h.channelMessages[channelID] = append(h.channelMessages[channelID], msg)
	if h.channelViews[msg.MessageID] == nil {
		h.channelViews[msg.MessageID] = make(map[string]struct{})
	}
	h.channelViews[msg.MessageID][claims.UserID] = struct{}{}
	h.mu.Unlock()

	writeJSON(w, http.StatusCreated, map[string]any{
		"success": true,
		"message": h.channelMessageToDTO(msg),
	})
}

func (h *Handler) handleRecordChannelViews(w http.ResponseWriter, r *http.Request) {
	claims, _, _, ok := h.requireAuth(w, r)
	if !ok {
		return
	}
	channelID := strings.TrimSpace(r.PathValue("id"))
	var req ChannelViewsBatchRequest
	dec := json.NewDecoder(http.MaxBytesReader(w, r.Body, 16*1024))
	dec.DisallowUnknownFields()
	if err := dec.Decode(&req); err != nil {
		sanitizer.WriteSanitizedError(w, http.StatusBadRequest, "channel_views_decode", err, sanitizer.GenericErrorMessage)
		return
	}
	if len(req.MessageIDs) > 100 {
		req.MessageIDs = req.MessageIDs[:100]
	}

	target := make(map[string]struct{}, len(req.MessageIDs))
	for _, raw := range req.MessageIDs {
		id := strings.TrimSpace(raw)
		if id != "" {
			target[id] = struct{}{}
		}
	}

	updatedCounts := make(map[string]int, len(target))
	h.mu.Lock()
	ch, exists := h.channels[channelID]
	if !exists || !h.canReadChannelLocked(ch, claims.UserID) {
		h.mu.Unlock()
		sanitizer.WriteSanitizedError(w, http.StatusNotFound, "channel_not_found", nil, "Channel not found.")
		return
	}
	msgs := h.channelMessages[channelID]
	for i := range msgs {
		m := &msgs[i]
		if _, wanted := target[m.MessageID]; !wanted {
			continue
		}
		if h.channelViews[m.MessageID] == nil {
			h.channelViews[m.MessageID] = make(map[string]struct{})
		}
		if _, seen := h.channelViews[m.MessageID][claims.UserID]; !seen {
			h.channelViews[m.MessageID][claims.UserID] = struct{}{}
			m.ViewCount++
		}
		updatedCounts[m.MessageID] = m.ViewCount
	}
	h.channelMessages[channelID] = msgs
	h.mu.Unlock()

	writeJSON(w, http.StatusOK, map[string]any{
		"success":     true,
		"view_counts": updatedCounts,
	})
}
