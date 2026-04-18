package io.quarkiverse.langchain4j.runtime;

import java.util.List;
import java.util.logging.Logger;

import dev.langchain4j.model.chat.ChatModel;
import dev.langchain4j.model.chat.listener.ChatModelListener;
import io.quarkus.runtime.StartupEvent;
import jakarta.enterprise.event.Observes;
import jakarta.enterprise.inject.Instance;
import jakarta.inject.Inject;
import jakarta.inject.Singleton;

/**
 * Runtime bean that automatically injects ChatModelListener beans into
 * user-produced ChatModel instances at application startup.
 *
 * This implements Option A from METRICS-LANGCHAIN4J-OTLP.md:
 * "@BuildStep with @Produces detection + Gizmo (recommended)"
 *
 * Problem (from METRICS-LANGCHAIN4J-OTLP.md section 1.2):
 * When users declare @Produces ChatModel beans, the Quarkus extension doesn't
 * automatically attach listeners. This results in missing metrics (langchain4j_aiservices_*)
 * and missing traces.
 *
 * Solution:
 * 1. Build-time: ListenersProcessor.detectUserProducedChatModels() detects @Produces ChatModel
 * 2. Build-time: ListenersProcessor registers this class as a SyntheticBeanBuildItem
 * 3. Runtime: CDI instantiates this @Singleton bean
 * 4. Startup: onApplicationStart() observes StartupEvent
 * 5. Startup: For each CDI ChatModel, attachListenersToModel() injects listeners via reflection
 *
 * Flow Diagram:
 *
 * BUILD-TIME:
 *   ListenersProcessor.spanListeners()
 *     └─ Register MetricsChatModelListener and SpanChatModelListener as CDI beans
 *
 *   ListenersProcessor.detectUserProducedChatModels()
 *     └─ Detect @Produces ChatModel bean exists
 *     └─ Register ListenersRecorder as SyntheticBeanBuildItem
 *
 * RUNTIME (Startup):
 *   CDI Boot
 *     └─ Instantiate ListenersRecorder (@Singleton)
 *     └─ Inject Instance<ChatModel> and Instance<ChatModelListener>
 *
 *   StartupEvent fired
 *     └─ onApplicationStart() invoked
 *     └─ For each ChatModel:
 *        └─ attachListenersToModel() uses reflection to inject listeners
 *
 * RESULT:
 *   ✓ Metrics listeners enabled → langchain4j_aiservices_* appear in /q/metrics
 *   ✓ OTEL listeners enabled → Traces sent to collector
 *
 * References: METRICS-LANGCHAIN4J-OTLP.md sections 5.1, 5.2, 5.4
 */
@Singleton
public class ListenersRecorder {

    private static final Logger log = Logger.getLogger(ListenersRecorder.class.getName());

    /**
     * Injected list of all ChatModel instances in the CDI container
     * This includes user-produced @Produces ChatModel beans
     */
    @Inject
    Instance<ChatModel> chatModels;

    /**
     * Injected list of all ChatModelListener instances available in the CDI container
     * These listeners are registered by ListenersProcessor.spanListeners()
     * - MetricsChatModelListener (if Micrometer is available)
     * - SpanChatModelListener (if OpenTelemetry is available)
     */
    @Inject
    Instance<ChatModelListener> listeners;

    /**
     * Called at application startup to attach available ChatModelListener beans
     * to user-produced ChatModel instances.
     *
     * This is the core mechanism that fixes the issue: we observe the StartupEvent
     * and use reflection to inject listeners into each ChatModel bean.
     *
     * @param event the StartupEvent fired by Quarkus at application startup
     */
    void onApplicationStart(@Observes StartupEvent event) {
        // Collect all available listeners from the CDI container
        List<ChatModelListener> listenerList = listeners.stream().toList();

        if (listenerList.isEmpty()) {
            // No listeners available, nothing to inject
            return;
        }

        // Attempt to attach listeners to each ChatModel instance
        // This is safe even if some ChatModels don't support listeners
        // (error handling is done in attachListenersToModel)
        chatModels.forEach(model -> attachListenersToModel(model, listenerList));
    }

    /**
     * Attempts to attach listeners to a ChatModel instance via reflection.
     *
     * Why reflection?
     * - ChatModel interface doesn't expose a public addListeners() method
     * - LangChain4j implementations (OpenAiChatModel, OllamaChatModel, etc.)
     *   have a protected 'listeners' field
     * - We use reflection to access and modify this field
     *
     * Implementation notes:
     * - Field is protected List<ChatModelListener>
     * - If field is null, we create a new list
     * - If field exists, we append new listeners to it
     * - Error handling is graceful (logging, no exceptions)
     *
     * @param model the ChatModel instance to attach listeners to
     * @param listenersToAdd the ChatModelListener instances to inject
     */
    private void attachListenersToModel(ChatModel model, List<ChatModelListener> listenersToAdd) {
        try {
            // Access the protected 'listeners' field via reflection
            // This works for LangChain4j implementations
            var field = model.getClass().getDeclaredField("listeners");
            field.setAccessible(true);

            @SuppressWarnings("unchecked")
            List<ChatModelListener> existingListeners = (List<ChatModelListener>) field.get(model);

            if (existingListeners != null) {
                // Field already has a list (append new listeners to it)
                existingListeners.addAll(listenersToAdd);
            } else {
                // Field is null (set it to the new list)
                field.set(model, listenersToAdd);
            }

            // Log successful injection
            log.info("Successfully attached " + listenersToAdd.size() + " ChatModelListener(s) to "
                    + model.getClass().getSimpleName() + " instance. "
                    + "Listeners: " + listenersToAdd.stream()
                            .map(l -> l.getClass().getSimpleName())
                            .reduce((a, b) -> a + ", " + b)
                            .orElse("(none)"));

        } catch (NoSuchFieldException e) {
            // ChatModel doesn't have a 'listeners' field
            // This is expected for non-LangChain4j ChatModel implementations
            log.warning("ChatModel " + model.getClass().getSimpleName()
                    + " does not have a 'listeners' field. Listener injection skipped. "
                    + "This is expected for non-LangChain4j ChatModel implementations. "
                    + "Consider implementing custom listener support in your ChatModel.");

        } catch (IllegalAccessException e) {
            // Cannot access field due to security restrictions
            log.warning("Could not access 'listeners' field on ChatModel "
                    + model.getClass().getSimpleName() + " due to access restrictions: " + e.getMessage());

        } catch (Exception e) {
            // Unexpected error during reflection
            // We log but don't rethrow to avoid breaking startup
            log.warning("Unexpected error attaching listeners to ChatModel "
                    + model.getClass().getSimpleName() + ": " + e.getClass().getSimpleName()
                    + " - " + e.getMessage());
        }
    }
}

