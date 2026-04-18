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

public class ListenersProcessor {

    @BuildStep
    public void spanListeners(Capabilities capabilities, Optional<MetricsCapabilityBuildItem> metricsCapability,
                              BuildProducer<AdditionalBeanBuildItem> additionalBeanProducer) {
        var addOpenTelemetrySpan = capabilities.isPresent(Capability.OPENTELEMETRY_TRACER);
        if (addOpenTelemetrySpan) {
            additionalBeanProducer.produce(
                    AdditionalBeanBuildItem.builder().addBeanClass(SpanChatModelListener.class).setUnremovable().build());
        }

        var addMicrometerMetrics = metricsCapability.isPresent()
                && metricsCapability.get().metricsSupported(MetricsFactory.MICROMETER);
        if (addMicrometerMetrics) {
            additionalBeanProducer.produce(
                    AdditionalBeanBuildItem.builder().addBeanClass(MetricsChatModelListener.class).setUnremovable().build());
        }
    }

    @BuildStep
    void detectUserProducedChatModels(
            BeanDiscoveryFinishedBuildItem beanDiscovery,
            Capabilities capabilities,
            Optional<MetricsCapabilityBuildItem> metricsCapability,
            BuildProducer<SyntheticBeanBuildItem> syntheticBeans) {

        boolean hasOtel = capabilities.isPresent(Capability.OPENTELEMETRY_TRACER);
        boolean hasMicrometer = metricsCapability.isPresent()
                && metricsCapability.get().metricsSupported("micrometer");

        if (!hasOtel && !hasMicrometer) {
            return;
        }

        boolean hasUserProducedChatModel = beanDiscovery.getBeans().stream()
                .filter(BeanInfo::isProducerMethod)
                .anyMatch(b -> b.getTypes().stream()
                        .anyMatch(t -> t.name().equals(DotName.createSimple(ChatModel.class))));

        if (!hasUserProducedChatModel) {
            return;
        }

        // Registra um bean sintético que, em runtime, injeta os listeners no ChatModel
        // produzido pelo usuário via StartupEvent observer.

        // Register the ListenersRecorder bean, which will observe StartupEvent
        // and inject listeners into user-produced ChatModel instances
        syntheticBeans.produce(SyntheticBeanBuildItem.configure(ListenersRecorder.class)
                .unremovable()
                .done());
    }
}
