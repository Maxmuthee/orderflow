package io.github.maxmuthee.orderflow.payment.config;

import io.github.maxmuthee.orderflow.common.events.Topics;
import org.apache.kafka.clients.admin.NewTopic;
import org.apache.kafka.common.TopicPartition;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.kafka.config.TopicBuilder;
import org.springframework.kafka.core.KafkaTemplate;
import org.springframework.kafka.listener.DeadLetterPublishingRecoverer;
import org.springframework.kafka.listener.DefaultErrorHandler;
import org.springframework.util.backoff.FixedBackOff;
import tools.jackson.core.JacksonException;

@Configuration
public class KafkaConfig {

    // both topics, not just the one this service writes: see Topics.PARTITIONS
    @Bean
    NewTopic orderEvents() {
        return TopicBuilder.name(Topics.ORDER_EVENTS).partitions(Topics.PARTITIONS).replicas(1).build();
    }

    @Bean
    NewTopic paymentEvents() {
        return TopicBuilder.name(Topics.PAYMENT_EVENTS).partitions(Topics.PARTITIONS).replicas(1).build();
    }

    @Bean
    NewTopic deadLetters() {
        return TopicBuilder.name(Topics.ORDER_EVENTS + Topics.DLT_SUFFIX).partitions(1).replicas(1).build();
    }

    /**
     * A message that keeps failing is retried 3 times, 500 ms apart, then parked on
     * "<topic>.dlt" so it stops blocking its partition. Unreadable JSON goes straight there.
     */
    @Bean
    DefaultErrorHandler kafkaErrorHandler(KafkaTemplate<?, ?> template) {
        var recoverer = new DeadLetterPublishingRecoverer(template,
                (record, ex) -> new TopicPartition(record.topic() + Topics.DLT_SUFFIX, -1));
        var handler = new DefaultErrorHandler(recoverer, new FixedBackOff(500L, 3));
        handler.addNotRetryableExceptions(JacksonException.class, IllegalArgumentException.class);
        return handler;
    }
}
