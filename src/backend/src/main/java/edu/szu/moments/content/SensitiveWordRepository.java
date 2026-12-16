package edu.szu.moments.content;

import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.repository.query.Param;
import org.springframework.data.jpa.repository.Query;

import java.util.Optional;

interface SensitiveWordRepository extends JpaRepository<SensitiveWordEntity, Long> {
    @Query(value = "SELECT word FROM sensitive_words WHERE enabled = TRUE "
            + "AND LOCATE(normalized_word, :text) > 0 ORDER BY CHAR_LENGTH(normalized_word) DESC, id ASC LIMIT 1",
            nativeQuery = true)
    Optional<String> findFirstMatch(@Param("text") String normalizedText);
    @org.springframework.data.jpa.repository.Lock(jakarta.persistence.LockModeType.PESSIMISTIC_WRITE)
    @Query("select w from SensitiveWordEntity w where w.id = :id")
    Optional<SensitiveWordEntity> lockById(@Param("id") long id);

    Optional<SensitiveWordEntity> findByNormalizedWordHash(String normalizedWordHash);
    Page<SensitiveWordEntity> findAllByOrderByIdDesc(Pageable pageable);
}
