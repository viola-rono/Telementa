package auth

import (
	"encoding/json"
	"net/http"
	"net/http/httptest"
	"testing"
)

func TestChannelMessagesJoinMuteViewsAndDoubleTick(t *testing.T) {
	h, mux, tokens := newTestMuxAndTokens()
	dfpAlice := "dfp-ch-msg-alice"
	dfpBob := "dfp-ch-msg-bob"
	alice, _, _ := tokens.IssueInitialPair("u_alice", "alice@telefam.company", dfpAlice)
	bob, _, _ := tokens.IssueInitialPair("u_bob", "bob@telefam.company", dfpBob)

	// Alice creates a public channel
	createRec := httptest.NewRecorder()
	mux.ServeHTTP(createRec, authReq("POST", "/v1/channels", CreateChannelRequest{
		Name:       "Date hub",
		Username:   "date_hub_chan",
		Visibility: "public",
	}, alice.AccessToken, dfpAlice))
	if createRec.Code != http.StatusCreated {
		t.Fatalf("expected 201, got %d", createRec.Code)
	}
	var created CreateChannelResponse
	_ = json.Unmarshal(createRec.Body.Bytes(), &created)
	chID := created.Channel.ChannelID

	// Bob cannot send before joining
	blockedSend := httptest.NewRecorder()
	mux.ServeHTTP(blockedSend, authReq("POST", "/v1/channels/"+chID+"/messages", SendChannelMessageRequest{
		ClientOpID:  "op_bob_before",
		MessageType: "text",
		BodyText:    "Hello",
	}, bob.AccessToken, dfpBob))
	if blockedSend.Code != http.StatusForbidden {
		t.Fatalf("expected 403 before join, got %d", blockedSend.Code)
	}

	// Bob joins channel -> subscriber count becomes 2
	joinRec := httptest.NewRecorder()
	mux.ServeHTTP(joinRec, authReq("POST", "/v1/channels/"+chID+"/join", nil, bob.AccessToken, dfpBob))
	if joinRec.Code != http.StatusOK {
		t.Fatalf("expected 200 on join, got %d", joinRec.Code)
	}

	// Bob toggles mute
	muteRec := httptest.NewRecorder()
	mux.ServeHTTP(muteRec, authReq("PUT", "/v1/channels/"+chID+"/mute", ChannelMuteRequest{IsMuted: true}, bob.AccessToken, dfpBob))
	if muteRec.Code != http.StatusOK {
		t.Fatalf("expected 200 on mute, got %d", muteRec.Code)
	}

	// Bob sends message after joining -> defaults to delivered (double tick) and view_count=1
	sendRec := httptest.NewRecorder()
	mux.ServeHTTP(sendRec, authReq("POST", "/v1/channels/"+chID+"/messages", SendChannelMessageRequest{
		ClientOpID:  "op_bob_1",
		MessageType: "text",
		BodyText:    "Welcome everyone",
	}, bob.AccessToken, dfpBob))
	if sendRec.Code != http.StatusCreated {
		t.Fatalf("expected 201 on send, got %d: %s", sendRec.Code, sendRec.Body.String())
	}
	var sendResp struct {
		Success bool              `json:"success"`
		Message ChannelMessageDTO `json:"message"`
	}
	_ = json.Unmarshal(sendRec.Body.Bytes(), &sendResp)
	if sendResp.Message.DeliveryStatus != "delivered" || sendResp.Message.ViewCount != 1 {
		t.Fatalf("unexpected delivery/views: %+v", sendResp.Message)
	}

	// Alice views Bob's message twice -> deduplicated view_count must equal 2
	for i := 0; i < 2; i++ {
		vRec := httptest.NewRecorder()
		mux.ServeHTTP(vRec, authReq("POST", "/v1/channels/"+chID+"/views", ChannelViewsBatchRequest{
			MessageIDs: []string{sendResp.Message.MessageID},
		}, alice.AccessToken, dfpAlice))
		var vResp struct {
			ViewCounts map[string]int `json:"view_counts"`
		}
		_ = json.Unmarshal(vRec.Body.Bytes(), &vResp)
		if vResp.ViewCounts[sendResp.Message.MessageID] != 2 {
			t.Fatalf("attempt %d expected deduplicated count 2, got %+v", i, vResp.ViewCounts)
		}
	}
}
