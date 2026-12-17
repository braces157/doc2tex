package dev.doc2tex.team;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.amqp.core.Message;
import org.springframework.amqp.core.MessageBuilder;
import org.springframework.amqp.core.MessageDeliveryMode;
import org.springframework.amqp.core.Queue;
import org.springframework.amqp.rabbit.annotation.RabbitListener;
import org.springframework.amqp.rabbit.core.RabbitTemplate;
import org.springframework.context.annotation.Bean;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

@Component
class ExtractionQueue {
    private static final String QUEUE = "doc2tex.invoice.extract.v1";
    private static final Logger log = LoggerFactory.getLogger(ExtractionQueue.class);
    private final JdbcClient jdbc;
    private final RabbitTemplate rabbit;
    private final ExtractionJobs jobs;
    private final InvoiceExtractor extractor;

    ExtractionQueue(JdbcClient jdbc, RabbitTemplate rabbit, ExtractionJobs jobs, InvoiceExtractor extractor) {
        this.jdbc = jdbc;
        this.rabbit = rabbit;
        this.jobs = jobs;
        this.extractor = extractor;
    }

    @Bean
    static Queue extractionRequests() {
        return new Queue(QUEUE, true);
    }

    @Scheduled(fixedDelayString = "${team.dispatch-ms:1500}")
    void publishOrRetryDueInvoices() {
        var ids = jdbc.sql("""
                WITH due AS (
                    SELECT id FROM invoice WHERE dispatch_at <= now()
                    ORDER BY dispatch_at LIMIT 20 FOR UPDATE SKIP LOCKED
                )
                UPDATE invoice SET dispatch_at = now() + interval '30 seconds'
                FROM due WHERE invoice.id = due.id RETURNING invoice.id
                """).query(UUID.class).list();
        for (var id : ids) {
            try {
                rabbit.send(QUEUE, MessageBuilder.withBody(id.toString().getBytes(StandardCharsets.US_ASCII))
                        .setDeliveryMode(MessageDeliveryMode.PERSISTENT).build());
            } catch (org.springframework.amqp.AmqpException unavailable) {
                log.warn("Broker unavailable. Pending extractions will be published again.");
                break;
            }
        }
    }

    @RabbitListener(queues = QUEUE)
    void consume(Message message) {
        if (message.getBody().length != 36) return;
        UUID id;
        try { id = UUID.fromString(new String(message.getBody(), StandardCharsets.US_ASCII)); }
        catch (IllegalArgumentException invalid) { return; }
        var job = jobs.claim(id);
        if (job == null) return;
        Extraction result;
        try {
            result = extractor.extract(job.filename(), job.bytes());
        } catch (IOException | IllegalArgumentException badDocument) {
            jobs.failed(job, "Could not read this file. Check the format, scan quality and OCR setup, then retry.");
            return;
        } catch (RuntimeException unexpected) {
            log.error("Extraction failed with {}", unexpected.getClass().getName());
            jobs.failed(job, "Extraction failed. Retry or ask the operator to check the worker.");
            return;
        }
        jobs.complete(job, result);
    }
}
