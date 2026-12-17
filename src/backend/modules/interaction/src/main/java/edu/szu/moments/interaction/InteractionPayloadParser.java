package edu.szu.moments.interaction;

import java.util.Set;

import com.fasterxml.jackson.databind.JsonNode;
import org.springframework.stereotype.Component;

import edu.szu.moments.posts.PostFailure;

@Component
public class InteractionPayloadParser {
    private static final Set<String> RATING_FIELDS = Set.of("score");
    private static final Set<String> COMMENT_FIELDS = Set.of("content", "imageIds", "clientRequestId");

    public int parseScore(JsonNode body) {
        requireObject(body, "评分请求必须是对象");
        rejectUnknownFields(body, RATING_FIELDS);
        JsonNode score = body.get("score");
        if (score == null || !score.isIntegralNumber() || !score.canConvertToInt()
                || score.intValue() < 1 || score.intValue() > 5) {
            throw PostFailure.invalid("score 必须为 1–5 的 JSON 整数");
        }
        return score.intValue();
    }

    public String parseComment(JsonNode body) {
        return parseCommentInput(body).content();
    }

    public InteractionModels.CommentInput parseCommentInput(JsonNode body) {
        requireObject(body, "评论请求必须是对象");
        rejectUnknownFields(body, COMMENT_FIELDS);
        var ids = new java.util.ArrayList<Long>();
        if (body.has("imageIds")) {
            JsonNode images = body.get("imageIds");
            if (!images.isArray() || images.size() > 3) throw PostFailure.invalid("最多选择三张图片");
            for (JsonNode id : images) {
                if (!id.isIntegralNumber() || !id.canConvertToLong())
                    throw PostFailure.invalid("图片编号无效");
                ids.add(id.longValue());
            }
        }
        if (body.has("content") && !body.get("content").isTextual()) throw PostFailure.invalid("评论须为文字");
        if (body.has("clientRequestId") && !body.get("clientRequestId").isTextual())
            throw PostFailure.invalid("请求标识无效");
        return new InteractionModels.CommentInput(body.path("content").asText(""), ids,
            body.path("clientRequestId").textValue());
    }

    private static void requireObject(JsonNode body, String message) {
        if (body == null || !body.isObject()) {
            throw PostFailure.invalid(message);
        }
    }

    private static void rejectUnknownFields(JsonNode body, Set<String> allowed) {
        body.fieldNames().forEachRemaining(name -> {
            if (!allowed.contains(name)) {
                throw PostFailure.invalid("不支持的字段：" + name);
            }
        });
    }
}
