package com.aiphoto.service;

import com.aiphoto.ai.AiServiceClient;
import com.aiphoto.ai.YoloCategories;
import com.aiphoto.repository.TagRepository;
import java.util.regex.Pattern;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.web.server.ResponseStatusException;

@Service
@RequiredArgsConstructor
public class TagTranslationService {
    private static final Pattern ENGLISH_NAME = Pattern.compile("[A-Za-z0-9 ._'&+()/:-]+");
    private static final Pattern LATIN_LETTER = Pattern.compile("[A-Za-z]");
    private static final Pattern HAN = Pattern.compile("\\p{IsHan}");
    private final TagRepository tags;
    private final AiServiceClient ai;

    public record Preview(Long id, String originalName, String chineseName, boolean merge) {}

    public Preview preview(Long id) {
        var tag = tags.findById(id).orElseThrow(
                () -> new ResponseStatusException(HttpStatus.NOT_FOUND, "标签不存在"));
        String original = tag.getName();
        if (!isEnglish(original)) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "请选择英文标签");
        }
        String translated = YoloCategories.chineseName(original);
        if (translated == null) {
            try {
                translated = ai.translateCaption(original);
            } catch (Exception exception) {
                throw new ResponseStatusException(HttpStatus.SERVICE_UNAVAILABLE,
                        "本地翻译暂不可用，请在模型管理中启用描述翻译模型", exception);
            }
        }
        if (!isChinese(translated)) {
            throw new ResponseStatusException(HttpStatus.UNPROCESSABLE_ENTITY, "未生成有效的中文标签");
        }
        String chinese = translated.strip();
        return new Preview(id, original, chinese, tags.findByName(chinese).isPresent());
    }

    static boolean isEnglish(String value) {
        return value != null && ENGLISH_NAME.matcher(value).matches() && LATIN_LETTER.matcher(value).find();
    }

    static boolean isChinese(String value) {
        return value != null && value.strip().length() <= 50 && HAN.matcher(value).find()
                && value.strip().chars().noneMatch(Character::isISOControl);
    }
}
