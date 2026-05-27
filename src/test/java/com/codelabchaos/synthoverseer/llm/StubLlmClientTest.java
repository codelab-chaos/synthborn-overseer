package com.codelabchaos.synthoverseer.llm;

import com.codelabchaos.synthoverseer.config.OverseerConfig;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class StubLlmClientTest {

    @Test
    void chatAlwaysReturnsAdvisoryStubReply() {
        StubLlmClient stub = new StubLlmClient();
        ChatResponse first = stub.chat(ChatRequest.singleTurn("any-model", "system", "hello"));
        ChatResponse second = stub.chat(ChatRequest.singleTurn("any-model", "system", "world"));

        assertEquals(first.content(), second.content(), "stub reply is deterministic");
        assertTrue(first.stub(), "stub flag set");
        assertEquals("stub", first.model());
        assertEquals("stub", first.finishReason());
    }

    @Test
    void stubMessageMentionsEnvVarsSoOperatorCanFixConfig() {
        StubLlmClient stub = new StubLlmClient();
        String msg = stub.message();

        assertTrue(msg.contains(OverseerConfig.ENV_BASE_URL),
                "stub message must name the base-url env var");
        assertTrue(msg.contains(OverseerConfig.ENV_MODEL),
                "stub message must name the model env var");
    }

    @Test
    void chatRequestSingleTurnBuildsSystemThenUserMessages() {
        ChatRequest req = ChatRequest.singleTurn("gpt-test", "you are helpful", "what is 2+2?");

        assertEquals("gpt-test", req.model());
        assertEquals(2, req.messages().size());
        assertEquals("system", req.messages().get(0).role());
        assertEquals("you are helpful", req.messages().get(0).content());
        assertEquals("user", req.messages().get(1).role());
        assertEquals("what is 2+2?", req.messages().get(1).content());
    }

    @Test
    void chatRequestRejectsInvalidInputs() {
        assertThrows(IllegalArgumentException.class,
                () -> new ChatRequest("", List.of(ChatMessage.user("hi")), null, null),
                "blank model");
        assertThrows(IllegalArgumentException.class,
                () -> new ChatRequest("m", List.of(), null, null),
                "empty messages");
        assertThrows(IllegalArgumentException.class,
                () -> new ChatRequest("m", List.of(ChatMessage.user("hi")), 5.0, null),
                "temperature out of range");
        assertThrows(IllegalArgumentException.class,
                () -> new ChatRequest("m", List.of(ChatMessage.user("hi")), null, 0),
                "non-positive maxTokens");
    }

    @Test
    void chatMessagesAreDefensivelyCopied() {
        java.util.ArrayList<ChatMessage> mutable = new java.util.ArrayList<>();
        mutable.add(ChatMessage.user("first"));
        ChatRequest req = new ChatRequest("m", mutable, null, null);
        mutable.add(ChatMessage.user("second"));

        assertEquals(1, req.messages().size(), "later mutation must not leak into the record");
    }

    @Test
    void chatResponseStubFactoryFlagsItAsStub() {
        ChatResponse r = ChatResponse.stubResponse("hello");
        assertEquals("hello", r.content());
        assertTrue(r.stub());
        assertEquals("stub", r.model());
        assertEquals("stub", r.finishReason());
    }

    @Test
    void stubClientReturnsTheSameMessageInstanceShape() {
        StubLlmClient stub = new StubLlmClient();
        ChatResponse r = stub.chat(ChatRequest.singleTurn("m", "s", "u"));
        // The advisory text exposed via message() must equal what chat() returns as content.
        assertSame(stub.message(), r.content().intern(),
                "stub content interns to the same advisory string the operator sees via message()");
    }
}
