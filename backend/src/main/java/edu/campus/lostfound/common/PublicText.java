package edu.campus.lostfound.common;

import java.text.Normalizer;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.regex.Pattern;

public final class PublicText {
    private static final Pattern PRIVATE_CONTACT = Pattern.compile(
            "[\\p{L}\\p{N}_.+%-]+@[\\p{L}\\p{N}.-]+\\.[\\p{L}]{2,}|(?<!\\d)(?:\\d{7,15}|1[3-9]\\d[ -]\\d{4}[ -]\\d{4}|0\\d{2,3}[- ]\\d{7,8})(?!\\d)",
            Pattern.CASE_INSENSITIVE);

    private PublicText() {}

    public static List<String> tags(List<String> values) {
        if (values == null) {
            return List.of();
        }
        if (values.size() > 5) {
            throw ApiFailure.validation("最多填写 5 个公开标签");
        }
        var tags = new LinkedHashSet<String>();
        for (String value : values) {
            String normalized = value == null ? null
                    : Normalizer.normalize(value, Normalizer.Form.NFKC).toLowerCase(Locale.ROOT);
            tags.add(validate(normalized, "标签", 1, 20));
        }
        return List.copyOf(tags);
    }

    public static String validate(String value, String label, int min, int max) {
        String text = bounded(value, label, min, max);
        if (PRIVATE_CONTACT.matcher(Normalizer.normalize(text, Normalizer.Form.NFKC)).find()) {
            throw ApiFailure.validation(label + "请使用公共地点或站内联系说明，勿填写私人电话和邮箱");
        }
        return text;
    }

    public static String bounded(String value, String label, int min, int max) {
        String cleaned = value == null ? "" : value.strip();
        int length = cleaned.codePointCount(0, cleaned.length());
        if (length < min || length > max || cleaned.indexOf(0) >= 0) {
            throw ApiFailure.validation(label + "须为 " + min + "～" + max + " 个字符");
        }
        return cleaned;
    }
}
