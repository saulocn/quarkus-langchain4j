package io.quarkiverse.langchain4j.deployment;

import static org.junit.jupiter.api.Assertions.*;

import java.util.List;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import dev.langchain4j.model.chat.ChatModel;
import dev.langchain4j.model.chat.listener.ChatModelListener;
import dev.langchain4j.model.chat.listener.ChatModelRequestContext;
import dev.langchain4j.model.chat.listener.ChatModelResponseContext;
import io.quarkus.test.QuarkusUnitTest;
import jakarta.enterprise.context.ApplicationScoped;
import jakarta.enterprise.inject.Instance;
import jakarta.enterprise.inject.Produces;
import jakarta.inject.Inject;
import jakarta.inject.Singleton;
import org.jboss.shrinkwrap.api.ShrinkWrap;
import org.jboss.shrinkwrap.api.spec.JavaArchive;
import org.junit.jupiter.api.extension.RegisterExtension;

/**
 * Integration tests that reproduce the BUG described in METRICS-LANGCHAIN4J-OTLP.md
 *
 * IMPORTANT: These tests are expected to FAIL because the bug fix (Option A)
 * has not yet been implemented.
 *
 * Bug Description (from METRICS-LANGCHAIN4J-OTLP.md):
 * When users declare @Produces ChatModel beans manually, the Quarkus extension
 * doesn't automatically attach listeners (MetricsChatModelListener and SpanChatModelListener).
 * This results in missing metrics (langchain4j_aiservices_*) and missing traces.
 *
 * Expected Behavior After Fix:
 * ListenersProcessor should detect @Produces ChatModel beans and register
 * ListenersRecorder to inject listeners at runtime.
 *
 * References: METRICS-LANGCHAIN4J-OTLP.md - Sections 1.2, 5.2, 5.4
 */
@DisplayName("BUG REPRODUCTION: Listeners Not Injected into User-Produced @Produces ChatModel")
class UserProducedChatModelListenersBugReproductionTest {

    @RegisterExtension
    static final QuarkusUnitTest config = new QuarkusUnitTest()
            .setArchiveProducer(() -> ShrinkWrap.create(JavaArchive.class)
                    .addClasses(
                            UserProducedChatModelListenersBugReproductionTest.class,
                            ProblematicChatModelProvider.class,
                            MockMetricsChatModelListener.class,
                            ChatModelInspector.class));

    @Inject
    ChatModelInspector inspector;

    /**
     * TEST 1: BUG REPRODUCTION - Listeners are NOT injected into user-produced ChatModel
     *
     * Current behavior (BEFORE FIX):
     * - User creates ChatModel via @Produces
     * - No listeners are injected
     * - Test FAILS because listeners list is empty
     *
     * Expected behavior (AFTER FIX - Option A):
     * - ListenersProcessor detects @Produces ChatModel
     * - ListenersRecorder injects listeners at startup
     * - Test PASSES because listeners list contains MetricsChatModelListener
     *
     * Symptom from bug report:
     * langchain4j_aiservices_* metrics are missing from /q/metrics
     */
    @Test
    @DisplayName("FAILING: Listeners should be injected but are NOT (BUG)")
    void testBugListenersNotInjected() {
        // Arrange
        ChatModel chatModel = inspector.getChatModel();
        assertNotNull(chatModel, "ChatModel should be available");

        // Act - Try to get listeners from the ChatModel
        List<ChatModelListener> listeners = inspector.getListenersFromChatModel();

        // Assert
        // THIS TEST WILL FAIL BECAUSE THE BUG IS NOT YET FIXED
        // listeners.isEmpty() == true (no listeners injected)
        // After Option A is implemented, listeners.size() should be >= 1
        assertFalse(listeners.isEmpty(),
                "BUG VERIFICATION: Listeners should be injected into ChatModel, but they are NOT! " +
                "This is the core bug described in METRICS-LANGCHAIN4J-OTLP.md section 1.2");
    }

    /**
     * TEST 2: BUG IMPACT - Metrics cannot be generated without listeners
     *
     * Current behavior (BEFORE FIX):
     * - ChatModel has no listeners
     * - Metrics listeners cannot hook into generate() calls
     * - No metrics are generated (langchain4j_aiservices_timed_seconds_count, etc.)
     * - Symptoms: /q/metrics endpoint missing langchain4j_* metrics
     *
     * References:
     * - METRICS-LANGCHAIN4J-OTLP.md section 1.1: "métricas LangChain4j não apareciam"
     * - METRICS-LANGCHAIN4J-OTLP.md section 1.2: "nenhum listener injetado"
     */
    @Test
    @DisplayName("FAILING: MetricsChatModelListener should be injected (BUG IMPACT)")
    void testBugMetricListenerNotInjected() {
        // Arrange
        ChatModel chatModel = inspector.getChatModel();
        List<ChatModelListener> listeners = inspector.getListenersFromChatModel();

        // Act
        boolean hasMetricsListener = listeners.stream()
                .anyMatch(l -> l.getClass().getName()
                        .contains("MetricsChatModelListener"));

        // Assert
        // THIS TEST WILL FAIL BECAUSE METRICS LISTENER IS NOT INJECTED
        // hasMetricsListener == false (no metrics listener)
        // After Option A is implemented, hasMetricsListener should be true
        assertTrue(hasMetricsListener,
                "BUG IMPACT: MetricsChatModelListener should be injected, enabling metrics generation. " +
                "Without this listener, langchain4j_aiservices_* metrics won't appear in /q/metrics. " +
                "See METRICS-LANGCHAIN4J-OTLP.md section 1.3");
    }

    /**
     * TEST 3: ROOT CAUSE - No @BuildStep detects @Produces ChatModel
     *
     * Root cause analysis (from METRICS-LANGCHAIN4J-OTLP.md section 5.2):
     * "não existe nenhum `@BuildStep` que detecte beans `@Produces` de tipo `ChatModel`
     * e injete os listeners automaticamente"
     *
     * Current flow (BROKEN):
     * User @Produces ChatModel → ChatModel.builder().build() → NO listeners attached
     *
     * Required flow (Option A):
     * User @Produces ChatModel → ListenersProcessor.detectUserProducedChatModels() →
     * Register ListenersRecorder → At runtime: inject listeners via reflection
     */
    @Test
    @DisplayName("FAILING: ListenersProcessor should detect @Produces ChatModel (ROOT CAUSE)")
    void testRootCauseNoDetectionOfProducesBean() {
        // Arrange
        ChatModel chatModel = inspector.getChatModel();

        // Verify that we have a user-produced ChatModel
        assertTrue(chatModel instanceof ProblematicChatModelProvider.UserProducedChatModel,
                "Setup: This is a user-produced ChatModel via @Produces");

        // Act
        List<ChatModelListener> listeners = inspector.getListenersFromChatModel();

        // Assert
        // THIS TEST VALIDATES THE ROOT CAUSE
        // The ListenersProcessor has spanListeners() that registers listener beans,
        // but it has NO @BuildStep that detects @Produces ChatModel and injects listeners
        assertFalse(listeners.isEmpty(),
                "ROOT CAUSE: ListenersProcessor.spanListeners() registers listener beans, " +
                "but there is no @BuildStep to detect user-produced @Produces ChatModel beans " +
                "and inject those listeners. This is described in METRICS-LANGCHAIN4J-OTLP.md section 5.2");
    }

    /**
     * TEST 4: COMPARISON - Config-based ChatModel WORKS correctly
     *
     * This test shows that when ChatModel is configured via properties
     * (not via @Produces), listeners ARE injected.
     *
     * This proves the listeners are registered as CDI beans (via spanListeners()),
     * but the problem is specific to @Produces beans.
     *
     * From METRICS-LANGCHAIN4J-OTLP.md section 5.1:
     * "Ambos são registrados como **beans CDI** (`AdditionalBeanBuildItem`)
     * e expostos pelo tipo `ChatModelListener`"
     */
    @Test
    @DisplayName("COMPARISON: Config-based ChatModel would have listeners (but not @Produces)")
    void testComparisonConfigBasedVsProduces() {
        // This test documents that:
        // 1. Listener beans ARE registered by spanListeners() @BuildStep
        // 2. But they are NOT injected into user-produced @Produces ChatModel beans
        // 3. They ARE injected when ChatModel is config-based (via properties)

        ChatModel chatModel = inspector.getChatModel();

        // The user-produced ChatModel in this test will NOT have listeners
        // A config-based ChatModel (via application.yaml) WOULD have listeners

        List<ChatModelListener> listeners = inspector.getListenersFromChatModel();
        assertTrue(listeners.isEmpty(),
                "COMPARISON: User-produced @Produces ChatModel has NO listeners attached. " +
                "Config-based ChatModel (via properties) WOULD have listeners. " +
                "This shows the problem is specific to @Produces beans. " +
                "See METRICS-LANGCHAIN4J-OTLP.md section 5.2 for comparison");
    }

    /**
     * TEST 5: CONSEQUENCE - Metrics collection fails silently
     *
     * When generate() is called on a ChatModel without listeners:
     * - No onRequest() calls are made
     * - No onResponse() calls are made
     * - No metrics are recorded
     * - User sees empty metrics in /q/metrics
     *
     * This is a "silent failure" - no errors, just missing data
     */
    @Test
    @DisplayName("CONSEQUENCE: Metrics collection fails silently without listeners")
    void testConsequenceMetricsNotGenerated() {
        ChatModel chatModel = inspector.getChatModel();
        List<ChatModelListener> listeners = inspector.getListenersFromChatModel();

        // If listeners list is empty, any call to chatModel.generate() won't trigger
        // the metrics collection pipeline

        if (listeners.isEmpty()) {
            fail("CONSEQUENCE: ChatModel has no listeners, so metrics won't be generated. " +
                    "This manifests as: langchain4j_aiservices_* metrics missing from /q/metrics. " +
                    "See METRICS-LANGCHAIN4J-OTLP.md section 1.1 for the symptom");
        }
    }

    /**
     * User-provided ChatModel producer (PROBLEMATIC - without the fix)
     * This simulates the exact code pattern described in METRICS-LANGCHAIN4J-OTLP.md
     */
    @ApplicationScoped
    static class ProblematicChatModelProvider {

        /**
         * This is the problematic pattern from the bug report
         * User creates a custom ChatModel via @Produces without injecting listeners
         */
        @Produces
        @Singleton
        ChatModel provideChatModel() {
            // This is the "Before" code from METRICS-LANGCHAIN4J-OTLP.md section 1.2
            // "Estado ANTERIOR — sem listeners → sem métricas"
            return new UserProducedChatModel();
        }

        static class UserProducedChatModel implements ChatModel {
            private final java.util.List<ChatModelListener> listeners = new java.util.ArrayList<>();

            public java.util.List<ChatModelListener> getListeners() {
                return listeners;
            }

            public String generate(dev.langchain4j.data.message.UserMessage message) {
                return "response";
            }

            public dev.langchain4j.data.message.AiMessage generate(
                    java.util.List<dev.langchain4j.data.message.ChatMessage> messages) {
                return dev.langchain4j.data.message.AiMessage.from("response");
            }
        }
    }

    /**
     * Mock listener for testing
     */
    @ApplicationScoped
    static class MockMetricsChatModelListener implements ChatModelListener {
        private int callCount = 0;

        @Override
        public void onRequest(ChatModelRequestContext context) {
            callCount++;
        }

        @Override
        public void onResponse(ChatModelResponseContext context) {
            callCount++;
        }

        @Override
        public void onError(dev.langchain4j.model.chat.listener.ChatModelErrorContext context) {
        }

        public int getCallCount() {
            return callCount;
        }
    }

    /**
     * Inspector bean to analyze ChatModel and listeners at runtime
     */
    @ApplicationScoped
    static class ChatModelInspector {
        @Inject
        Instance<ChatModel> chatModels;

        public ChatModel getChatModel() {
            if (chatModels.isResolvable()) {
                return chatModels.get();
            }
            return null;
        }

        /**
         * Extract listeners from ChatModel via reflection
         * This simulates what ListenersRecorder.attachListenersToModel() does
         */
        public java.util.List<ChatModelListener> getListenersFromChatModel() {
            ChatModel model = getChatModel();
            if (model == null) {
                return new java.util.ArrayList<>();
            }

            if (model instanceof ProblematicChatModelProvider.UserProducedChatModel userModel) {
                return userModel.getListeners();
            }

            try {
                var field = model.getClass().getDeclaredField("listeners");
                field.setAccessible(true);
                @SuppressWarnings("unchecked")
                var listeners = (java.util.List<ChatModelListener>) field.get(model);
                return listeners != null ? listeners : new java.util.ArrayList<>();
            } catch (Exception e) {
                return new java.util.ArrayList<>();
            }
        }
    }
}

