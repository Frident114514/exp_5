package edu.szu.moments.content;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;

import java.time.Instant;

@Entity
@Table(name = "sensitive_words")
class SensitiveWordEntity {
    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;
    @Column(nullable = false, length = 100)
    private String word;
    @Column(name = "normalized_word", nullable = false, columnDefinition = "TEXT")
    private String normalizedWord;
    @Column(name = "normalized_word_hash", nullable = false, unique = true, columnDefinition = "CHAR(64)")
    private String normalizedWordHash;
    @Column(nullable = false)
    private boolean enabled;
    @Column(name = "created_at", nullable = false)
    private Instant createdAt;
    @Column(name = "updated_at", nullable = false)
    private Instant updatedAt;

    protected SensitiveWordEntity() {}

    SensitiveWordEntity(String word, String normalizedWord, String normalizedWordHash,
                        boolean enabled, Instant now) {
        this.word = word;
        this.normalizedWord = normalizedWord;
        this.normalizedWordHash = normalizedWordHash;
        this.enabled = enabled;
        this.createdAt = now;
        this.updatedAt = now;
    }

    Long id() { return id; }
    String word() { return word; }
    String normalizedWord() { return normalizedWord; }
    String normalizedWordHash() { return normalizedWordHash; }
    boolean enabled() { return enabled; }
    Instant createdAt() { return createdAt; }
    Instant updatedAt() { return updatedAt; }

    void update(String word, String normalizedWord, String normalizedWordHash,
                boolean enabled, Instant now) {
        this.word = word;
        this.normalizedWord = normalizedWord;
        this.normalizedWordHash = normalizedWordHash;
        this.enabled = enabled;
        this.updatedAt = now;
    }

    void setEnabled(boolean enabled, Instant now) {
        this.enabled = enabled;
        this.updatedAt = now;
    }

    ContentModels.SensitiveWordView view() {
        return new ContentModels.SensitiveWordView(id, word, enabled, createdAt, updatedAt);
    }
}
