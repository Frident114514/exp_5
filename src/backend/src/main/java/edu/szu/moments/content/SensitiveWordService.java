package edu.szu.moments.content;

import static edu.szu.moments.content.ContentModels.*;

import edu.szu.moments.api.ApiFailure;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Sort;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.text.Normalizer;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.Locale;
import edu.szu.moments.posts.SensitiveWordPort;
import edu.szu.moments.media.search.SearchSensitiveWordPort;
import org.springframework.context.annotation.Primary;
import org.springframework.beans.factory.annotation.Qualifier;
import java.time.Clock;

@Primary
@Service
@Transactional(readOnly = true)
public class SensitiveWordService implements SensitiveWordPort, SearchSensitiveWordPort {
    @Override
    public boolean containsSensitive(String text) {
        return SearchSensitiveWordPort.baseline(text) || check(text).matched();
    }

    private final SensitiveWordRepository words;
    private final Clock clock;

    public SensitiveWordService(SensitiveWordRepository words,
                                @Qualifier("contentClock") Clock clock) {
        this.words = words;
        this.clock = clock;
    }


    @Override
    public FilterResult check(String text) {
        if (text == null || text.isEmpty()) return SensitiveWordPort.FilterResult.clean();
        return words.findFirstMatch(normalizeForMatch(text)).map(SensitiveWordPort.FilterResult::matched)
                .orElseGet(SensitiveWordPort.FilterResult::clean);
    }

    @Transactional
    public SensitiveWordView create(String rawWord, boolean enabled) {
        String word = validateWord(rawWord);
        String normalized = normalizeForMatch(word);
        String normalizedHash = hashNormalized(normalized);
        if (words.findByNormalizedWordHash(normalizedHash).isPresent()) {
            throw new ApiFailure(HttpStatus.CONFLICT, "CONFLICT", "敏感词已存在");
        }
        try {
            return words.saveAndFlush(new SensitiveWordEntity(
                    word, normalized, normalizedHash, enabled, clock.instant())).view();
        } catch (DataIntegrityViolationException failure) {
            throw new ApiFailure(HttpStatus.CONFLICT, "CONFLICT", "敏感词已存在");
        }
    }

    @Transactional
    public SensitiveWordView update(long id, String rawWord, Boolean enabled) {
        SensitiveWordEntity entity = find(id);
        String word = rawWord == null ? entity.word() : validateWord(rawWord);
        String normalized = rawWord == null ? entity.normalizedWord() : normalizeForMatch(word);
        String normalizedHash = rawWord == null ? entity.normalizedWordHash() : hashNormalized(normalized);
        boolean nextEnabled = enabled == null ? entity.enabled() : enabled;
        var duplicate = words.findByNormalizedWordHash(normalizedHash);
        if (duplicate.isPresent() && !duplicate.get().id().equals(id)) {
            throw new ApiFailure(HttpStatus.CONFLICT, "CONFLICT", "敏感词已存在");
        }
        entity.update(word, normalized, normalizedHash, nextEnabled, clock.instant());
        try {
            words.flush();
            return entity.view();
        } catch (DataIntegrityViolationException failure) {
            throw new ApiFailure(HttpStatus.CONFLICT, "CONFLICT", "敏感词已存在");
        }
    }

    @Transactional
    public void delete(long id) {
        SensitiveWordEntity entity = find(id);
        words.delete(entity);
    }

    @Transactional
    public SensitiveWordView setEnabled(long id, boolean enabled) {
        SensitiveWordEntity entity = find(id);
        entity.setEnabled(enabled, clock.instant());
        return entity.view();
    }

    public SensitiveWordPage list(int page, int pageSize) {
        if (page < 1 || pageSize < 1 || pageSize > 50 || (long) (page - 1) * pageSize > Integer.MAX_VALUE) {
            throw new ApiFailure(HttpStatus.BAD_REQUEST, "VALIDATION_ERROR", "分页参数无效");
        }
        var result = words.findAllByOrderByIdDesc(PageRequest.of(page - 1, pageSize, Sort.by(Sort.Direction.DESC, "id")));
        return new SensitiveWordPage(result.getContent().stream().map(SensitiveWordEntity::view).toList(),
                page, pageSize, result.getTotalElements());
    }

    private SensitiveWordEntity find(long id) {
        if (id < 1) throw new ApiFailure(HttpStatus.BAD_REQUEST, "VALIDATION_ERROR", "敏感词 ID 必须为正整数");
        return words.lockById(id).orElseThrow(() -> new ApiFailure(HttpStatus.NOT_FOUND, "NOT_FOUND", "敏感词不存在"));
    }

    static String validateWord(String rawWord) {
        String word = rawWord == null ? "" : rawWord.strip();
        int length = word.codePointCount(0, word.length());
        if (length < 1 || length > 100) {
            throw new ApiFailure(HttpStatus.BAD_REQUEST, "VALIDATION_ERROR", "敏感词长度须为 1–100 字符");
        }
        return word;
    }

    static String normalizeForMatch(String value) {
        return Normalizer.normalize(value, Normalizer.Form.NFKC).toLowerCase(Locale.ROOT);
    }

    static String hashNormalized(String value) {
        try {
            byte[] digest = MessageDigest.getInstance("SHA-256")
                    .digest(value.getBytes(StandardCharsets.UTF_8));
            StringBuilder hex = new StringBuilder(digest.length * 2);
            for (byte part : digest) {
                hex.append(Character.forDigit((part >>> 4) & 0x0f, 16));
                hex.append(Character.forDigit(part & 0x0f, 16));
            }
            return hex.toString();
        } catch (NoSuchAlgorithmException failure) {
            throw new IllegalStateException("SHA-256 is unavailable", failure);
        }
    }
}
