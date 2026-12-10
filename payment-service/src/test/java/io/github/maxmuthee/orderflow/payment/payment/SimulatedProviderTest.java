package io.github.maxmuthee.orderflow.payment.payment;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;

class SimulatedProviderTest {

    final SimulatedProvider provider = new SimulatedProvider(50_000_000);

    @Test
    void tokensAndLimitDecideTheOutcome() {
        assertThat(provider.charge("tok_visa", 739_600).succeeded()).isTrue();
        assertThat(provider.charge("tok_declined", 100).failureReason()).isEqualTo("card_declined");
        assertThat(provider.charge("tok_insufficient_funds", 100).failureReason()).isEqualTo("insufficient_funds");
        assertThat(provider.charge("tok_visa", 50_000_001).failureReason()).isEqualTo("amount_over_limit");
        assertThat(provider.charge("tok_visa", 50_000_000).succeeded()).isTrue();
    }
}
