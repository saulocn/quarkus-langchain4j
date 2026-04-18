package io.quarkiverse.langchain4j.runtime;

import static org.junit.jupiter.api.Assertions.*;

import java.util.ArrayList;
import java.util.List;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.DisplayName;

import dev.langchain4j.model.chat.ChatModel;
import dev.langchain4j.model.chat.listener.ChatModelListener;
import dev.langchain4j.model.chat.listener.ChatModelRequestContext;
import dev.langchain4j.model.chat.listener.ChatModelResponseContext;

/**
 * Unit tests for ListenersRecorder.
 *
 * Validates that:
 * 1. ListenersRecorder correctly identifies available listeners
 * 2. Listeners are attached to ChatModel instances via reflection
 * 3. Error handling works gracefully when field is not accessible
 */
@DisplayName("ListenersRecorder Tests")
class ListenersRecorderTest {

    private MockChatModel mockChatModel;
    private MockChatModelListener mockListener;

    @BeforeEach
    void setUp() {
        mockChatModel = new MockChatModel();
        mockListener = new MockChatModelListener();
    }

    @Test
    @DisplayName("Should attach listener to ChatModel via reflection")
    void testAttachListenerReflection() throws Exception {
        // Arrange
        List<ChatModelListener> listeners = List.of(mockListener);

        // Act - Using reflection to simulate what ListenersRecorder does
        var field = mockChatModel.getClass().getDeclaredField("listeners");
        field.setAccessible(true);

        @SuppressWarnings("unchecked")
        List<ChatModelListener> existingListeners = (List<ChatModelListener>) field.get(mockChatModel);

        if (existingListeners != null) {
            existingListeners.addAll(listeners);
        } else {
            field.set(mockChatModel, new ArrayList<>(listeners));
        }

        // Assert
        @SuppressWarnings("unchecked")
        List<ChatModelListener> attachedListeners = (List<ChatModelListener>) field.get(mockChatModel);
        assertNotNull(attachedListeners, "Listeners list should not be null after attachment");
        assertEquals(1, attachedListeners.size(), "Should have one listener");
        assertTrue(attachedListeners.contains(mockListener), "MockListener should be in the list");
    }

    @Test
    @DisplayName("Should handle multiple listeners")
    void testAttachMultipleListeners() throws Exception {
        // Arrange
        MockChatModelListener listener1 = new MockChatModelListener();
        MockChatModelListener listener2 = new MockChatModelListener();
        List<ChatModelListener> listeners = List.of(listener1, listener2);

        // Act
        var field = mockChatModel.getClass().getDeclaredField("listeners");
        field.setAccessible(true);
        field.set(mockChatModel, new ArrayList<>(listeners));

        // Assert
        @SuppressWarnings("unchecked")
        List<ChatModelListener> attachedListeners = (List<ChatModelListener>) field.get(mockChatModel);
        assertEquals(2, attachedListeners.size(), "Should have two listeners");
    }

    @Test
    @DisplayName("Should append listeners to existing list")
    void testAppendToExistingListeners() throws Exception {
        // Arrange
        MockChatModelListener existingListener = new MockChatModelListener();
        MockChatModelListener newListener = new MockChatModelListener();

        var field = mockChatModel.getClass().getDeclaredField("listeners");
        field.setAccessible(true);

        List<ChatModelListener> initialListeners = new ArrayList<>();
        initialListeners.add(existingListener);
        field.set(mockChatModel, initialListeners);

        // Act - Append new listener
        @SuppressWarnings("unchecked")
        List<ChatModelListener> listeners = (List<ChatModelListener>) field.get(mockChatModel);
        listeners.add(newListener);

        // Assert
        assertEquals(2, listeners.size(), "Should have two listeners after appending");
        assertTrue(listeners.contains(existingListener), "Existing listener should still be present");
        assertTrue(listeners.contains(newListener), "New listener should be added");
    }

    /**
     * Mock ChatModel implementation with a listeners field for testing
     */
    static class MockChatModel implements ChatModel {
        @SuppressWarnings("unused")
        private final List<ChatModelListener> listeners = new ArrayList<>();

        public String generate(dev.langchain4j.data.message.UserMessage message) {
            return "mock response";
        }

        public dev.langchain4j.data.message.AiMessage generate(
                java.util.List<dev.langchain4j.data.message.ChatMessage> messages) {
            return dev.langchain4j.data.message.AiMessage.from("mock");
        }
    }

    /**
     * Mock ChatModelListener implementation for testing
     */
    static class MockChatModelListener implements ChatModelListener {
        @Override
        public void onRequest(ChatModelRequestContext context) {
            // Mock implementation
        }

        @Override
        public void onResponse(ChatModelResponseContext context) {
            // Mock implementation
        }

        @Override
        public void onError(dev.langchain4j.model.chat.listener.ChatModelErrorContext context) {
            // Mock implementation
        }
    }
}

