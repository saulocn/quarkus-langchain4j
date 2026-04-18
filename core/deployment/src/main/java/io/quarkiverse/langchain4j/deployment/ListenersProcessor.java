package io.quarkiverse.langchain4j.deployment;

import java.util.Optional;

import dev.langchain4j.model.chat.ChatModel;
import io.quarkiverse.langchain4j.runtime.ListenersRecorder;
import io.quarkiverse.langchain4j.runtime.listeners.MetricsChatModelListener;
import io.quarkiverse.langchain4j.runtime.listeners.SpanChatModelListener;
import io.quarkus.arc.deployment.AdditionalBeanBuildItem;
import io.quarkus.arc.deployment.BeanDiscoveryFinishedBuildItem;
import io.quarkus.arc.deployment.SyntheticBeanBuildItem;
import io.quarkus.arc.processor.BeanInfo;
import io.quarkus.deployment.Capabilities;
import io.quarkus.deployment.Capability;
import io.quarkus.deployment.annotations.BuildProducer;
import io.quarkus.deployment.annotations.BuildStep;
import io.quarkus.deployment.metrics.MetricsCapabilityBuildItem;
import io.quarkus.runtime.metrics.MetricsFactory;
import org.jboss.jandex.DotName;

/**
 * Build-time processor for LangChain4J listener registration and injection.
 *
 * This processor implements Option A from METRICS-LANGCHAIN4J-OTLP.md:
 * "@BuildStep with @Produces detection + Gizmo (recommended)"
 *
 * Responsibilities:
 * 1. Register listener beans (MetricsChatModelListener, SpanChatModelListener) based on capabilities
 * 2. Detect user-produced @Produces ChatModel beans
 * 3. Register ListenersRecorder as a synthetic bean to inject listeners at runtime
 *
 * Flow:
 * - Build-time: Detect @Produces ChatModel using BeanDiscoveryFinishedBuildItem
 * - Runtime: ListenersRecorder observes StartupEvent and injects listeners via reflection
 */
public class ListenersProcessor {

    /**
     * Step 1: Register listener bean classes as CDI beans if capabilities are present.
     *
     * This method registers two listener types:
     * - MetricsChatModelListener: Enabled when Micrometer is available
     * - SpanChatModelListener: Enabled when OpenTelemetry tracer is available
     *
     * These beans are registered but not automatically attached to @Produces ChatModel beans.
     * That's the job of the detectUserProducedChatModels() method below.
     */
    @BuildStep
    public void spanListeners(Capabilities capabilities,
            Optional<MetricsCapabilityBuildItem> metricsCapability,
            BuildProducer<AdditionalBeanBuildItem> additionalBeanProducer) {

        // Register SpanChatModelListener if OpenTelemetry is present
        var addOpenTelemetrySpan = capabilities.isPresent(Capability.OPENTELEMETRY_TRACER);
        if (addOpenTelemetrySpan) {
            additionalBeanProducer.produce(
                    AdditionalBeanBuildItem.builder()
                            .addBeanClass(SpanChatModelListener.class)
                            .setUnremovable()
                            .build());
        }

        // Register MetricsChatModelListener if Micrometer is present
        var addMicrometerMetrics = metricsCapability.isPresent()
                && metricsCapability.get().metricsSupported(MetricsFactory.MICROMETER);
        if (addMicrometerMetrics) {
            additionalBeanProducer.produce(
                    AdditionalBeanBuildItem.builder()
                            .addBeanClass(MetricsChatModelListener.class)
                            .setUnremovable()
                            .build());
        }
    }

    /**
     * Step 2 (Option A): Detect user-produced @Produces ChatModel beans and register
     * a synthetic bean to inject listeners at runtime.
     *
     * This addresses the core issue described in METRICS-LANGCHAIN4J-OTLP.md:
     * - Problem: User creates ChatModel via @Produces, but listeners aren't injected
     * - Symptom: Metrics (langchain4j_aiservices_*) missing from /q/metrics
     * - Root cause: No @BuildStep to detect and inject listeners into @Produces beans
     *
     * Solution:
     * 1. Use BeanDiscoveryFinishedBuildItem to inspect all beans
     * 2. Filter for @Produces methods that return ChatModel type
     * 3. Register ListenersRecorder as a synthetic bean if found
     * 4. At runtime, ListenersRecorder will inject listeners via reflection
     *
     * References: METRICS-LANGCHAIN4J-OTLP.md sections 1.2, 5.2, 5.4
     */
    @BuildStep
    void detectUserProducedChatModels(
            BeanDiscoveryFinishedBuildItem beanDiscovery,
            Capabilities capabilities,
            Optional<MetricsCapabilityBuildItem> metricsCapability,
            BuildProducer<SyntheticBeanBuildItem> syntheticBeans) {

        // Check if any listeners will be available for injection
        boolean hasOtel = capabilities.isPresent(Capability.OPENTELEMETRY_TRACER);
        boolean hasMicrometer = metricsCapability.isPresent()
                && metricsCapability.get().metricsSupported("micrometer");

        if (!hasOtel && !hasMicrometer) {
            // No listeners are available, so no injection needed
            return;
        }

        // Detect if user has declared a @Produces ChatModel bean
        // This is the key step: we're looking for producer methods that return ChatModel type
        boolean hasUserProducedChatModel = beanDiscovery.getBeans().stream()
                // Filter for producer methods (methods annotated with @Produces)
                .filter(BeanInfo::isProducerMethod)
                // Check if any of the bean's types is ChatModel
                .anyMatch(b -> b.getTypes().stream()
                        .anyMatch(t -> t.name().equals(DotName.createSimple(ChatModel.class))));

        if (!hasUserProducedChatModel) {
            // User hasn't produced any ChatModel beans, nothing to do
            return;
        }

        // Register ListenersRecorder as a synthetic bean
        // This bean will observe StartupEvent at runtime and inject listeners
        // into all ChatModel instances using reflection on the 'listeners' field
        syntheticBeans.produce(SyntheticBeanBuildItem.configure(ListenersRecorder.class)
                .unremovable()
                .done());
    }
}


