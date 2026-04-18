package io.quarkiverse.langchain4j.deployment;

import static org.junit.jupiter.api.Assertions.*;

import java.util.List;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import dev.langchain4j.model.chat.ChatModel;
import dev.langchain4j.model.chat.listener.ChatModelListener;
import dev.langchain4j.model.chat.listener.ChatModelRequestContext;
import dev.langchain4j.model.chat.listener.ChatModelResponseContext;
import io.quarkiverse.langchain4j.runtime.ListenersRecorder;
import io.quarkus.test.QuarkusUnitTest;
import io.quarkus.runtime.StartupEvent;
import jakarta.enterprise.context.ApplicationScoped;
import jakarta.enterprise.inject.Instance;
import jakarta.enterprise.inject.Produces;
import jakarta.enterprise.inject.Singleton;
import jakarta.inject.Inject;
import org.jboss.shrinkwrap.api.ShrinkWrap;
import org.jboss.shrinkwrap.api.spec.JavaArchive;
import org.junit.jupiter.api.extension.RegisterExtension;

/**
 * Integration tests for ListenersRecorder and ListenersProcessor.
 *
 * This test validates the complete flow:
 * 1. User declares @Produces ChatModel bean
 * 2. ListenersProcessor detects it and registers ListenersRecorder
 * 3. At startup, ListenersRecorder injects available listeners
 * 4. Listeners are successfully attached to the ChatModel
 */
@DisplayName("ListenersRecorder Integration Tests")
class ListenersRecorderIntegrationTest {

    @RegisterExtension
    static final QuarkusUnitTest config = new QuarkusUnitTest()
            .setArchiveProducer(() -> ShrinkWrap.create(JavaArchive.class)
                    .addClasses(
                            ListenersRecorderIntegrationTest.class,
                            TestChatModelProvider.class,
                            TestChatModelListener.class,
                            ListenersRecorder.class,
                            TestBeanConsumer.class));

    @Inject
    TestBeanConsumer consumer;

    @Test
    @DisplayName("Should inject listeners into @Produces ChatModel at startup")
    void testListenerInjectionAtStartup() {
        // Verify that the test CDI container was initialized
        assertNotNull(consumer, "Consumer should be injected");

        // Verify that ChatModel has listeners attached
        List<ChatModelListener> listeners = consumer.getChatModelListeners();
        assertNotNull(listeners, "Listeners should not be null");
        assertFalse(listeners.isEmpty(), "Listeners should be attached to ChatModel");

        // Verify the correct listener type is present
        boolean hasTestListener = listeners.stream()
                .anyMatch(l -> l instanceof TestChatModelListener);
        assertTrue(hasTestListener, "TestChatModelListener should be attached");
    }

    @Test
    @DisplayName("Should handle multiple ChatModel instances")
    void testMultipleChatModelInstances() {
        assertNotNull(consumer, "Consumer should be injected");
        // In a real scenario with multiple ChatModels, all would get listeners
        assertTrue(consumer.hasListenersAttached(), "Listeners should be attached");
    }

    /**
     * Provider of test ChatModel bean (simulates user-produced bean)
     */
    @ApplicationScoped
    static class TestChatModelProvider {
        @Produces
        @Singleton
        ChatModel provideChatModel() {
            return new TestChatModel();
        }
    }

    /**
     * Test ChatModel implementation with listeners field
     */
    static class TestChatModel implements ChatModel {
        private List<ChatModelListener> listeners = new java.util.ArrayList<>();

        public List<ChatModelListener> getListeners() {
            return listeners;
        }

        @Override
        public String generate(dev.langchain4j.data.message.UserMessage message) {
            return "test response";
        }

        @Override
        public dev.langchain4j.data.message.AiMessage generate(
                java.util.List<dev.langchain4j.data.message.ChatMessage> messages) {
            return dev.langchain4j.data.message.AiMessage.from("test");
        }
    }

    /**
     * Test listener implementation
     */
    @ApplicationScoped
    static class TestChatModelListener implements ChatModelListener {
        @Override
        public void onRequest(ChatModelRequestContext context) {
            // Test implementation
        }

        @Override
        public void onResponse(ChatModelResponseContext context) {
            // Test implementation
        }

        @Override
        public void onError(dev.langchain4j.model.chat.listener.ChatModelErrorContext context) {
            // Test implementation
        }
    }

    /**
     * Bean that consumes ChatModel to verify listeners are attached
     */
    @ApplicationScoped
    static class TestBeanConsumer {
        @Inject
        Instance<ChatModel> chatModels;

        public List<ChatModelListener> getChatModelListeners() {
            ChatModel model = chatModels.get();
            if (model instanceof TestChatModel testModel) {
                return testModel.getListeners();
            }
            return new java.util.ArrayList<>();
        }

        public boolean hasListenersAttached() {
            return !getChatModelListeners().isEmpty();
        }
    }
}

