package edu.szu.moments.interaction;

import java.net.URI;
import java.text.Normalizer;
import java.util.Set;

import com.fasterxml.jackson.databind.JsonNode;

import edu.szu.moments.interaction.CampusModels.*;
import edu.szu.moments.posts.PostFailure;

final class CampusInput {
    private CampusInput() {}

    static Submission submission(JsonNode body) {
        requireObject(body);
        Type type = enumValue(Type.class, string(body, "type", 7));
        return switch (type) {
            case DISH -> {
                fields(body, Set.of("type", "name", "campus", "cafeteria", "floor", "imageUrl", "locationDescription"));
                yield new Submission(type, identity(body, "name", 100), identity(body, "campus", 64),
                    identity(body, "cafeteria", 64), identity(body, "floor", 24), "",
                    imageUrl(string(body, "imageUrl", 2048)), string(body, "locationDescription", 500));
            }
            case TEACHER -> {
                fields(body, Set.of("type", "name", "department", "imageUrl"));
                yield new Submission(type, identity(body, "name", 100), "", "", "",
                    identity(body, "department", 100),
                    body.hasNonNull("imageUrl") ? imageUrl(string(body, "imageUrl", 2048)) : null, null);
            }
        };
    }

    static Review review(JsonNode body) {
        requireObject(body);
        fields(body, Set.of("decision", "reason"));
        Decision decision = enumValue(Decision.class, string(body, "decision", 7));
        if (decision == Decision.APPROVE && body.has("reason")) {
            throw PostFailure.invalid("批准时无需填写拒绝原因");
        }
        return new Review(decision, decision == Decision.REJECT ? string(body, "reason", 500) : null);
    }

    static int score(JsonNode body) {
        requireObject(body);
        fields(body, Set.of("score"));
        JsonNode score = body.get("score");
        if (score == null || !score.isIntegralNumber() || !score.canConvertToInt()
                || score.intValue() < 1 || score.intValue() > 5) {
            throw PostFailure.invalid("score 必须为 1–5 的 JSON 整数");
        }
        return score.intValue();
    }

    static String comment(JsonNode body) {
        requireObject(body);
        fields(body, Set.of("content"));
        return string(body, "content", 500);
    }

    private static String identity(JsonNode body, String field, int limit) {
        return bounded(Normalizer.normalize(string(body, field, limit), Normalizer.Form.NFKC)
            .strip().replaceAll("(?U)\\s+", " "), field, limit);
    }

    private static String string(JsonNode body, String field, int limit) {
        JsonNode value = body.path(field);
        if (!value.isTextual()) throw PostFailure.invalid(field + " 必须为字符串");
        return bounded(value.textValue().strip(), field, limit);
    }

    private static String bounded(String value, String field, int limit) {
        if (value.isEmpty() || value.codePointCount(0, value.length()) > limit) {
            throw PostFailure.invalid(field + " 长度须为 1–" + limit + " 字符");
        }
        return value;
    }

    private static String imageUrl(String value) {
        try {
            URI url = URI.create(value);
            boolean http = "https".equalsIgnoreCase(url.getScheme()) || "http".equalsIgnoreCase(url.getScheme());
            boolean local = url.getScheme() == null && url.getRawAuthority() == null;
            if ((local || (http && url.getHost() != null && url.getUserInfo() == null))
                    && url.getRawPath() != null && url.getRawPath().matches("/api/v1/media/[1-9][0-9]*/content")
                    && url.getRawQuery() == null && url.getRawFragment() == null) {
                // Store a same-origin URL; the server never fetches a user-supplied origin.
                return url.getRawPath();
            }
        } catch (IllegalArgumentException ignored) {
            // Use the common validation response.
        }
        throw PostFailure.invalid("imageUrl 必须指向项目媒体图片内容");
    }

    private static void requireObject(JsonNode body) {
        if (body == null || !body.isObject()) throw PostFailure.invalid("请求必须是 JSON 对象");
    }

    private static void fields(JsonNode body, Set<String> fields) {
        body.fieldNames().forEachRemaining(field -> {
            if (!fields.contains(field)) throw PostFailure.invalid("不支持的字段：" + field);
        });
    }

    private static <T extends Enum<T>> T enumValue(Class<T> type, String value) {
        try {
            return Enum.valueOf(type, value);
        } catch (IllegalArgumentException failure) {
            throw PostFailure.invalid("不支持的 " + type.getSimpleName() + " 值");
        }
    }
}
