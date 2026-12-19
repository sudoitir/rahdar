package io.github.sudoitir.rahdar.system.kafka.web;

import io.github.sudoitir.rahdar.kernel.gate.HeldResponse;
import io.github.sudoitir.rahdar.system.kafka.KafkaQuotaChanges;
import io.github.sudoitir.rahdar.system.kafka.KafkaQuotas;
import io.github.sudoitir.rahdar.system.kafka.web.KafkaQuotaViews.QuotaChangeRequest;
import io.github.sudoitir.rahdar.system.kafka.web.KafkaQuotaViews.QuotaPage;
import io.github.sudoitir.rahdar.system.kafka.web.KafkaQuotaViews.QuotaPreviewView;
import io.github.sudoitir.rahdar.system.kafka.web.KafkaQuotaViews.QuotaView;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/** A Kafka cluster's client quotas under {@code /clusters/{id}/kafka/quotas} (ADR-0265). */
@RestController
@RequestMapping("/clusters/{clusterId}/kafka")
@RequiredArgsConstructor
public class KafkaQuotaController {

    private final KafkaQuotas quotas;
    private final KafkaQuotaChanges changes;

    @GetMapping("/quotas")
    public QuotaPage quotas(
            @PathVariable UUID clusterId,
            @RequestParam(required = false) String type,
            @RequestParam(required = false) String name) {
        return quotas.list(clusterId, type, name);
    }

    @PostMapping("/quotas:preview")
    public QuotaPreviewView preview(@PathVariable UUID clusterId, @RequestBody QuotaChangeRequest request) {
        return quotas.preview(clusterId, request);
    }

    @HeldResponse
    @PostMapping("/quotas:apply")
    public QuotaView apply(@PathVariable UUID clusterId, @RequestBody QuotaChangeRequest request) {
        return changes.apply(clusterId, request);
    }
}
