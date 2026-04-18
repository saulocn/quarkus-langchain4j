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
 * user-produced ChatModel beans. This bean observes StartupEvent and attempts to
 * attach available listeners to all CDI ChatModel instances via reflection.
 *
 * Implements Opção A from docs/METRICS-LANGCHAIN4J-OTLP.md section 5.4:
 * "@BuildStep com detecção de @Produces + Gizmo (recomendada)"
 *
 * This bean is registered as a synthetic bean by ListenersProcessor when it
 * detects that:
 * 1. User has declared a @Produces ChatModel bean
 * 2. ChatModelListener beans are available (from capabilities: OpenTelemetry or Micrometer)
 *
 * The flow is:
 * BUILD-TIME: ListenersProcessor.detectUserProducedChatModels()
 *   └─ registerListenerAttacherBean() registers this class as SyntheticBeanBuildItem
 * RUNTIME: Application startup
 *   └─ CDI instantiates this @Singleton bean
 *   └─ onApplicationStart() observes StartupEvent
 *   └─ Iterates over ChatModel instances and injects listeners via reflection
 */
@Singleton
public class ListenersRecorder {

    private static final Logger log = Logger.getLogger(ListenersRecorder.class.getName());

    @Inject
    Instance<ChatModel> chatModels;

    @Inject
    Instance<ChatModelListener> listeners;

    /**
     * Called at application startup to attach available ChatModelListener beans
     * to user-produced ChatModel instances via reflection.
     */
    void onApplicationStart(@Observes StartupEvent event) {
        List<ChatModelListener> listenerList = listeners.stream().toList();

        if (listenerList.isEmpty()) {
            return; // No listeners to attach
        }

        chatModels.forEach(model -> attachListenersToModel(model, listenerList));
    }

    /**
     * Attempts to attach listeners to a ChatModel instance via reflection.
     * ChatModel implementations like OpenAiChatModel have a protected 'listeners' field
     * that is a List<ChatModelListener>.
     *
     * @param model the ChatModel instance
     * @param listenersToAdd the listeners to attach
     */
    private void attachListenersToModel(ChatModel model, List<ChatModelListener> listenersToAdd) {
        try {
            // Access the 'listeners' field via reflection
            var field = model.getClass().getDeclaredField("listeners");
            field.setAccessible(true);

            @SuppressWarnings("unchecked")
            List<ChatModelListener> existingListeners = (List<ChatModelListener>) field.get(model);

            if (existingListeners != null) {
                // Field already has a list, add to it
                existingListeners.addAll(listenersToAdd);
            } else {
                // Field is null, set it to the new list
                field.set(model, listenersToAdd);
            }

            log.info("Successfully attached " + listenersToAdd.size() + " ChatModelListener(s) to "
                    + model.getClass().getSimpleName());

        } catch (NoSuchFieldException e) {
            log.warning("ChatModel " + model.getClass().getSimpleName()
                    + " does not have a 'listeners' field. Listener injection skipped. "
                    + "This is expected for non-LangChain4j ChatModel implementations.");
        } catch (IllegalAccessException e) {
            log.warning("Could not access 'listeners' field on ChatModel "
                    + model.getClass().getSimpleName() + ": " + e.getMessage());
        } catch (Exception e) {
            log.warning("Unexpected error attaching listeners to ChatModel: " + e.getMessage());
        }
    }
}

