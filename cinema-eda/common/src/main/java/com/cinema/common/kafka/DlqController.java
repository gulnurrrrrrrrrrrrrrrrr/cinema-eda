package com.cinema.common.kafka;

import com.cinema.common.events.Topics;
import org.apache.kafka.clients.consumer.ConsumerConfig;
import org.apache.kafka.clients.consumer.ConsumerRecord;
import org.apache.kafka.clients.consumer.KafkaConsumer;
import org.apache.kafka.clients.producer.ProducerRecord;
import org.apache.kafka.common.TopicPartition;
import org.apache.kafka.common.header.Header;
import org.apache.kafka.common.serialization.StringDeserializer;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.kafka.core.KafkaTemplate;
import org.springframework.kafka.support.KafkaHeaders;
import org.springframework.web.bind.annotation.*;

import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.*;
import java.util.concurrent.TimeUnit;

/**
 * Просмотр и повторная обработка (replay) сообщений из DLQ.
 *  GET  /admin/dlq/{topic}         - все сообщения DLT-топика (с причиной ошибки)
 *  POST /admin/dlq/{topic}/replay  - переотправить ещё не переотправленные сообщения в исходный топик.
 * Replay использует отдельную consumer group "dlq-replayer", поэтому каждое сообщение переотправляется один раз.
 * Консьюмеры идемпотентны, поэтому повторная доставка в другие группы безопасна.
 */
@RestController
@RequestMapping("/admin/dlq")
public class DlqController {

    private static final Logger log = LoggerFactory.getLogger(DlqController.class);

    private final KafkaTemplate<String, String> kafka;
    private final String bootstrap;

    public DlqController(KafkaTemplate<String, String> kafka,
                         @Value("${spring.kafka.bootstrap-servers}") String bootstrap) {
        this.kafka = kafka;
        this.bootstrap = bootstrap;
    }

    public record DlqMessage(int partition, long offset, String key, String originalTopic,
                             String failedGroup, String error, String value) {
    }

    @GetMapping("/{topic}")
    public List<DlqMessage> inspect(@PathVariable String topic) {
        checkDlt(topic);
        try (KafkaConsumer<String, String> consumer = new KafkaConsumer<>(props(null))) {
            List<TopicPartition> partitions = consumer.partitionsFor(topic).stream()
                    .map(p -> new TopicPartition(topic, p.partition())).toList();
            consumer.assign(partitions);
            consumer.seekToBeginning(partitions);
            Map<TopicPartition, Long> end = consumer.endOffsets(partitions);
            List<DlqMessage> result = new ArrayList<>();
            long deadline = System.currentTimeMillis() + 5000;
            while (System.currentTimeMillis() < deadline && !reachedEnd(consumer, end)) {
                for (ConsumerRecord<String, String> r : consumer.poll(Duration.ofMillis(300))) {
                    result.add(toMessage(r));
                }
            }
            result.sort(Comparator.comparingInt(DlqMessage::partition).thenComparingLong(DlqMessage::offset));
            return result;
        }
    }

    @PostMapping("/{topic}/replay")
    public Map<String, Object> replay(@PathVariable String topic) throws Exception {
        checkDlt(topic);
        int replayed = 0;
        try (KafkaConsumer<String, String> consumer = new KafkaConsumer<>(props("dlq-replayer"))) {
            consumer.subscribe(List.of(topic));
            long deadline = System.currentTimeMillis() + 8000;
            int emptyPolls = 0;
            while (System.currentTimeMillis() < deadline && emptyPolls < 3) {
                var records = consumer.poll(Duration.ofMillis(1000));
                if (records.isEmpty() && !consumer.assignment().isEmpty()) {
                    emptyPolls++;
                    continue;
                }
                for (ConsumerRecord<String, String> r : records) {
                    String original = header(r, KafkaHeaders.DLT_ORIGINAL_TOPIC);
                    String target = original != null ? original : topic.replace(Topics.DLT_SUFFIX, "");
                    ProducerRecord<String, String> out = new ProducerRecord<>(target, r.key(), r.value());
                    Header cid = r.headers().lastHeader("correlationId");
                    if (cid != null) {
                        out.headers().add(cid);
                    }
                    kafka.send(out).get(10, TimeUnit.SECONDS);
                    replayed++;
                    log.info("DLQ replay: {}-{}@{} -> {}", r.topic(), r.partition(), r.offset(), target);
                }
                consumer.commitSync();
            }
        }
        return Map.of("topic", topic, "replayed", replayed);
    }

    private Properties props(String groupId) {
        Properties p = new Properties();
        p.put(ConsumerConfig.BOOTSTRAP_SERVERS_CONFIG, bootstrap);
        p.put(ConsumerConfig.KEY_DESERIALIZER_CLASS_CONFIG, StringDeserializer.class.getName());
        p.put(ConsumerConfig.VALUE_DESERIALIZER_CLASS_CONFIG, StringDeserializer.class.getName());
        p.put(ConsumerConfig.ENABLE_AUTO_COMMIT_CONFIG, "false");
        p.put(ConsumerConfig.AUTO_OFFSET_RESET_CONFIG, "earliest");
        if (groupId != null) {
            p.put(ConsumerConfig.GROUP_ID_CONFIG, groupId);
        }
        return p;
    }

    private static boolean reachedEnd(KafkaConsumer<String, String> c, Map<TopicPartition, Long> end) {
        return end.entrySet().stream().allMatch(e -> c.position(e.getKey()) >= e.getValue());
    }

    private static DlqMessage toMessage(ConsumerRecord<String, String> r) {
        return new DlqMessage(r.partition(), r.offset(), r.key(),
                header(r, KafkaHeaders.DLT_ORIGINAL_TOPIC),
                header(r, KafkaHeaders.DLT_ORIGINAL_CONSUMER_GROUP),
                header(r, KafkaHeaders.DLT_EXCEPTION_MESSAGE),
                r.value());
    }

    private static String header(ConsumerRecord<String, String> r, String name) {
        Header h = r.headers().lastHeader(name);
        return h == null ? null : new String(h.value(), StandardCharsets.UTF_8);
    }

    private static void checkDlt(String topic) {
        if (!topic.endsWith(Topics.DLT_SUFFIX)) {
            throw new IllegalArgumentException("Ожидается DLT-топик, например booking-events.DLT");
        }
    }
}
