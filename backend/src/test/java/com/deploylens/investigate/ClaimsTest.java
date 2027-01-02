package com.deploylens.investigate;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;

class ClaimsTest {

    @Test
    void onlyClaimsThatCiteExistingEvidenceSurvive() {
        var claims = InvestigationService.claims("""
                Summary
                - The deploy lowered the timeout [2][2]
                - It is definitely DNS.
                - Cosmic rays [9]
                INSUFFICIENT EVIDENCE""", 3);
        assertThat(claims).singleElement().satisfies(c -> {
            assertThat(c.text()).isEqualTo("The deploy lowered the timeout");
            assertThat(c.citations()).containsExactly(2);
        });
    }
}
