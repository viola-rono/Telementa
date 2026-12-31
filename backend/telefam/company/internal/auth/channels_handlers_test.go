package auth

import (
	"encoding/json"
	"net/http"
	"net/http/httptest"
	"strings"
	"testing"
)

func TestCreateChannelValidationUniquenessAndAvatarOwnership(t *testing.T) {
	h, mux, tokens := newTestMuxAndTokens()
	dfpAlice := "device-ch-alice"
	dfpBob := "device-ch-bob"
	alicePair, _, _ := tokens.IssueInitialPair("u_alice", "alice@telefam.company", dfpAlice)
	bobPair, _, _ := tokens.IssueInitialPair("u_bob", "bob@telefam.company", dfpBob)

	// Reserved username check
	checkRes := httptest.NewRecorder()
	mux.ServeHTTP(checkRes, authReq("GET", "/v1/channels/check-username?u=telefam", nil, alicePair.AccessToken, dfpAlice))
	if checkRes.Code != http.StatusOK {
		t.Fatalf("expected 200, got %d", checkRes.Code)
	}
	var chk ChannelUsernameCheckResponse
	_ = json.Unmarshal(checkRes.Body.Bytes(), &chk)
	if chk.Available || chk.Reason != "reserved" {
		t.Fatalf("expected reserved username, got %+v", chk)
	}

	// Private channel automatically enables invite link and returns one-time raw invite token
	reqPayload := CreateChannelRequest{
		ClientOpID:    "op_ch_1",
		Name:          "Telefam Updates",
		Username:      "Telefam_Updates",
		Description:   "Release notes",
		Visibility:    "private",
		InviteEnabled: false,
	}
	rec := httptest.NewRecorder()
	mux.ServeHTTP(rec, authReq("POST", "/v1/channels", reqPayload, alicePair.AccessToken, dfpAlice))
	if rec.Code != http.StatusCreated {
		t.Fatalf("expected 201, got %d: %s", rec.Code, rec.Body.String())
	}
	var created CreateChannelResponse
	_ = json.Unmarshal(rec.Body.Bytes(), &created)
	if !created.Success || created.Channel == nil {
		t.Fatalf("unexpected create response: %+v", created)
	}
	if !created.Channel.InviteEnabled || !strings.HasPrefix(created.Channel.InviteLink, "t.me/+") {
		t.Fatalf("private channel must return invite link, got %+v", created.Channel)
	}

	// Duplicate username from Bob must return 409 Conflict
	dupPayload := CreateChannelRequest{
		Name:       "Copycat",
		Username:   "telefam_updates",
		Visibility: "public",
	}
	dupRec := httptest.NewRecorder()
	mux.ServeHTTP(dupRec, authReq("POST", "/v1/channels", dupPayload, bobPair.AccessToken, dfpBob))
	if dupRec.Code != http.StatusConflict {
		t.Fatalf("expected 409 on duplicate username, got %d", dupRec.Code)
	}

	// Idempotent retry returns same channel without duplicating invite token
	idemRec := httptest.NewRecorder()
	mux.ServeHTTP(idemRec, authReq("POST", "/v1/channels", reqPayload, alicePair.AccessToken, dfpAlice))
	if idemRec.Code != http.StatusOK {
		t.Fatalf("expected 200 on idempotent retry, got %d", idemRec.Code)
	}

	// Cross-account avatar hijack attempt must return 403
	h.mu.Lock()
	h.mediaMeta["m_alice_only"] = nil
	h.mediaOwners["m_alice_only"] = "u_alice"
	h.mu.Unlock()
	hijackPayload := CreateChannelRequest{
		Name:          "Bob Channel",
		Username:      "bob_updates_ok",
		AvatarMediaID: "m_alice_only",
		Visibility:    "public",
	}
	hijackRec := httptest.NewRecorder()
	mux.ServeHTTP(hijackRec, authReq("POST", "/v1/channels", hijackPayload, bobPair.AccessToken, dfpBob))
	if hijackRec.Code != http.StatusForbidden {
		t.Fatalf("expected 403 on cross-account avatar reuse, got %d", hijackRec.Code)
	}
}
