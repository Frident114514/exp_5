package edu.szu.moments.posts;

/** Shared content-filtering boundary for the posts and interaction modules. */
public interface SensitiveWordPort {
    FilterResult check(String text);

    record FilterResult(boolean matched, String word) {
        public static FilterResult clean() {
            return new FilterResult(false, null);
        }

        public static FilterResult matched(String word) {
            return new FilterResult(true, word);
        }
    }
}
