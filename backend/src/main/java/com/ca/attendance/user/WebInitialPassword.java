package com.ca.attendance.user;

import com.ca.attendance.common.ApiException;
import com.ibm.icu.text.Transliterator;
import org.springframework.context.annotation.Profile;
import org.springframework.stereotype.Component;

import java.util.Locale;
import java.util.Map;

@Component
@Profile("web")
public final class WebInitialPassword {
    private static final Map<Integer, String> SURNAMES = Map.of(
            (int) '单', "s", (int) '解', "x", (int) '区', "o", (int) '仇', "q",
            (int) '查', "z", (int) '曾', "z", (int) '翟', "z", (int) '乐', "y");
    private final Transliterator pinyin = Transliterator.getInstance("Han-Latin; Latin-ASCII; Lower");

    // ICU 的转换器共享可变状态。仅用于建档和导入预检，不在登录时重新推算。
    public synchronized String generate(String studentNo, String name) {
        String suffix = UserInputPolicy.defaultPassword(studentNo);
        StringBuilder initials = new StringBuilder();
        for (int cp : name.codePoints().toArray()) {
            if (Character.isWhitespace(cp) || cp == '·' || cp == '-') continue;
            String initial = initials.isEmpty() ? SURNAMES.get(cp) : null;
            if (initial == null) {
                String text = Character.toString(cp);
                String roman = Character.UnicodeScript.of(cp) == Character.UnicodeScript.HAN
                        ? pinyin.transliterate(text) : text.toLowerCase(Locale.ROOT);
                if (!roman.matches("[a-z]+")) {
                    throw ApiException.badRequest("姓名含无法识别的字符，请核对姓名后再建档");
                }
                initial = roman.substring(0, 1);
            }
            initials.append(initial);
        }
        if (initials.isEmpty() || initials.length() + suffix.length() > UserInputPolicy.PASSWORD_MAX_LENGTH) {
            throw ApiException.badRequest("无法生成初始密码，请核对姓名长度和格式");
        }
        return initials + suffix;
    }
}
