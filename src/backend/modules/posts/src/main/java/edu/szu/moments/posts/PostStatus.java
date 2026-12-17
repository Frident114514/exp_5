package edu.szu.moments.posts;

import java.util.Locale;

/**
 * 互助动态的对外中文状态（M07 第 4 周）。
 * 内部枚举（aidStatus / appointments.business_status / gapStatus）保持不变，
 * 对外展示与 status 筛选使用本枚举的中文状态名；缺人、失物的实际状态由服务端按业务规则计算。
 */
public enum PostStatus {
    UNRESOLVED("未解决", PostEntity.Kind.HELP),
    RESOLVED("已解决", PostEntity.Kind.HELP),
    RECRUITING("招募中", PostEntity.Kind.HELP_WANTED),
    FULL("已满员", PostEntity.Kind.HELP_WANTED),
    ENDED("已结束", PostEntity.Kind.HELP_WANTED),
    SEARCHING("寻找中", PostEntity.Kind.LOST_FOUND),
    FOUND("已找回", PostEntity.Kind.LOST_FOUND),
    CLOSED("已关闭", PostEntity.Kind.LOST_FOUND);

    private final String label;
    private final PostEntity.Kind kind;

    PostStatus(String label, PostEntity.Kind kind) {
        this.label = label;
        this.kind = kind;
    }

    public String label() {
        return label;
    }

    public PostEntity.Kind kind() {
        return kind;
    }

    /** 按中文状态名查找；不是中文状态名时返回 null。 */
    public static PostStatus fromLabel(String value) {
        if (value == null) {
            return null;
        }
        String label = value.strip();
        for (PostStatus status : values()) {
            if (status.label.equals(label)) {
                return status;
            }
        }
        return null;
    }

    /**
     * 把内部生效状态映射为对外中文状态。
     * 主工程由 M02 的 BUSINESS 表达式计算内部状态（HELP 用 aid_status，缺人/失物用 appointments），
     * 这里只做无歧义的中文映射；普通动态返回 null。
     */
    public static String label(PostEntity.Kind kind, String internalStatus) {
        if (kind == null || kind == PostEntity.Kind.NORMAL || internalStatus == null || internalStatus.isBlank()) {
            return null;
        }
        String code = internalStatus.strip().toUpperCase(Locale.ROOT);
        return switch (kind) {
            case HELP -> switch (code) {
                case "UNRESOLVED" -> UNRESOLVED.label;
                case "RESOLVED" -> RESOLVED.label;
                default -> null;
            };
            case HELP_WANTED -> switch (code) {
                case "OPEN" -> RECRUITING.label;
                case "FULL" -> FULL.label;
                case "DEADLINE_PASSED", "CLOSED", "RESOLVED", "ENDED" -> ENDED.label;
                default -> null;
            };
            case LOST_FOUND -> switch (code) {
                case "OPEN" -> SEARCHING.label;
                case "RESOLVED" -> FOUND.label;
                case "CLOSED" -> CLOSED.label;
                default -> null;
            };
            case NORMAL -> null;
        };
    }

    /**
     * 解析单个 type 对应的状态：
     * 优先接受中文对外状态名，其次兼容内部枚举（OPEN/FULL/DEADLINE_PASSED/CLOSED/RESOLVED/UNRESOLVED）。
     * kind 为 null 时仅允许调用方先按中文状态名推断 kind；内部枚举必须有 kind 才能消歧。
     */
    public static PostStatus parse(String value, PostEntity.Kind kind) {
        if (value == null || value.isBlank()) {
            return null;
        }
        String raw = value.strip();
        PostStatus byLabel = fromLabel(raw);
        if (byLabel != null) {
            if (kind != null && byLabel.kind != kind) {
                throw PostFailure.invalid(errorMessage(kind));
            }
            return byLabel;
        }
        if (kind == null) {
            throw PostFailure.invalid("status 使用内部枚举值时须同时指定 kind");
        }
        String code = raw.toUpperCase(Locale.ROOT);
        return switch (kind) {
            case HELP -> switch (code) {
                case "UNRESOLVED" -> UNRESOLVED;
                case "RESOLVED" -> RESOLVED;
                default -> throw PostFailure.invalid(errorMessage(kind));
            };
            case HELP_WANTED -> switch (code) {
                case "OPEN" -> RECRUITING;
                case "FULL" -> FULL;
                case "DEADLINE_PASSED", "CLOSED", "RESOLVED" -> ENDED;
                default -> throw PostFailure.invalid(errorMessage(kind));
            };
            case LOST_FOUND -> switch (code) {
                case "OPEN" -> SEARCHING;
                case "RESOLVED" -> FOUND;
                case "CLOSED" -> CLOSED;
                default -> throw PostFailure.invalid(errorMessage(kind));
            };
            case NORMAL -> throw PostFailure.invalid("普通动态没有互助状态");
        };
    }

    private static String errorMessage(PostEntity.Kind kind) {
        return switch (kind) {
            case HELP -> "status 对 HELP 须为 未解决、已解决（或 UNRESOLVED、RESOLVED）";
            case HELP_WANTED -> "status 对 HELP_WANTED 须为 招募中、已满员、已结束（或 OPEN、FULL、DEADLINE_PASSED、CLOSED、RESOLVED）";
            case LOST_FOUND -> "status 对 LOST_FOUND 须为 寻找中、已找回、已关闭（或 OPEN、RESOLVED、CLOSED）";
            case NORMAL -> "普通动态没有互助状态";
        };
    }
}
