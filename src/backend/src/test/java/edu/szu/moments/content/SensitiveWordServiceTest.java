package edu.szu.moments.content;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.when;

import edu.szu.moments.api.ApiFailure;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.Optional;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

@ExtendWith(MockitoExtension.class)
class SensitiveWordServiceTest {
    @Mock SensitiveWordRepository words;
    private SensitiveWordService service;

    @BeforeEach
    void setUp() {
        service = new SensitiveWordService(words,
                Clock.fixed(Instant.parse("2026-11-30T00:00:00Z"), ZoneOffset.UTC));
    }

    @Test
    void cleanTextAndEnabledMatchUseNormalizedRule() {
        when(words.findFirstMatch("this contains badword")).thenReturn(Optional.of("badword"));

        assertThat(service.check("This contains BADWORD").matched()).isTrue();
        assertThat(service.check(" ").matched()).isFalse();
    }

    @Test
    void blankWordIsRejectedAndDuplicateIsConflict() {
        assertThatThrownBy(() -> service.create("  ", true))
                .isInstanceOf(ApiFailure.class)
                .satisfies(error -> assertThat(((ApiFailure) error).code()).isEqualTo("VALIDATION_ERROR"));

        when(words.findByNormalizedWordHash(SensitiveWordService.hashNormalized("badword")))
                .thenReturn(Optional.of(new SensitiveWordEntity(
                        "badword", "badword", SensitiveWordService.hashNormalized("badword"),
                        true, Instant.now())));
        assertThatThrownBy(() -> service.create("BADWORD", true))
                .isInstanceOf(ApiFailure.class)
                .satisfies(error -> assertThat(((ApiFailure) error).code()).isEqualTo("CONFLICT"));
    }

    @Test
    void normalizedTextCanExpandBeyondTheRawWordLimit() {
        String raw = "\uFDFA".repeat(100);
        String normalized = SensitiveWordService.normalizeForMatch(raw);

        assertThat(SensitiveWordService.validateWord(raw).codePointCount(0, raw.length())).isEqualTo(100);
        assertThat(normalized.codePointCount(0, normalized.length())).isEqualTo(1800);
        assertThat(SensitiveWordService.hashNormalized(normalized)).hasSize(64);
    }
}
