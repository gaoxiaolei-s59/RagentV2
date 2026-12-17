package org.puregxl.ragent.rag.rag.core.memory.profile;

import lombok.Value;
import org.puregxl.ragent.framework.exception.ClientException;

import java.util.Map;
import java.util.Optional;
import java.util.regex.Pattern;

/** 只解析用户整句发出的明确指令，禁止从助手回复、摘要和普通聊天推断用户画像。 */
@Value
public class ProfileCommand {

    private static final Map<String, String> FIELDS = Map.of(
            "称呼", "name", "职业", "occupation", "语言", "language",
            "技术栈", "tech_stack", "编码风格", "coding_style", "回答风格", "answer_style",
            "项目", "project", "偏好", "preference", "框架", "framework", "ORM", "preferred_orm");
    private static final Pattern REMEMBER = Pattern.compile("^(?:请)?(?:帮我)?记住([：:，, ]*+)(.+)$");
    private static final Pattern FIELD = Pattern.compile("^(?:我的)?([一-龥A-Za-z_]+?)\\s*(?:是|为|[：:=])\\s*(.+)$");
    private static final Pattern SENSITIVE = Pattern.compile(
            "(?i)密码|密钥|验证码|身份证|银行卡|令牌|password|secret|api[-_ ]?key|token|sk-[a-z0-9_-]{12,}");

    String key;
    String value;

    /** API 也只接受支持的画像字段，不允许用户定义系统指令或额外身份字段。 */
    public static String checkKey(String key) {
        if (!FIELDS.containsValue(key)) {
            throw new ClientException("不支持的画像字段");
        }
        return key;
    }

    public static ProfileCommand change(String key, String value) {
        if (value == null || value.isBlank() || value.length() > 160 ||
                value.codePoints().anyMatch(Character::isISOControl) || SENSITIVE.matcher(value).find()) {
            throw new ClientException("画像内容须为 1 到 160 个字符的单行文本，请勿保存敏感信息");
        }
        return new ProfileCommand(checkKey(key), value.strip());
    }

    /** 区分普通提问与明确要求记住但内容不合规的请求。 */
    public static boolean requested(String question) {
        String text = question.strip();
        return REMEMBER.matcher(text).matches() && !text.contains("？") && !text.contains("?")
                && !text.matches(".*[吗么呢][。！!]?$");
    }

    public static Optional<ProfileCommand> parse(String question) {
        if (!requested(question)) {
            return Optional.empty();
        }
        var match = REMEMBER.matcher(question.strip().replaceFirst("[。！!]$", ""));
        if (!match.matches()) {
            return Optional.empty();
        }
        String text = match.group(2).strip();
        var field = FIELD.matcher(text);
        try {
            if (field.matches()) {
                String name = switch (field.group(1)) {
                    case "名字", "昵称" -> "称呼";
                    case "回复语言", "回答语言" -> "语言";
                    case "编程风格" -> "编码风格";
                    default -> field.group(1);
                };
                String key = FIELDS.getOrDefault(name, name);
                if (FIELDS.containsValue(key)) {
                    return Optional.of(change(key, field.group(2)));
                }
            }
            if (text.startsWith("我叫")) {
                return Optional.of(change("name", text.substring(2)));
            }
            if (text.startsWith("我是")) {
                return Optional.of(change("occupation", text.substring(2)));
            }
            // 自由表达需要明确的分隔符或偏好表述，避免把“记住这个词怎么翻译”当成指令。
            if (!match.group(1).isEmpty() || text.startsWith("我喜欢") || text.startsWith("我不喜欢")
                    || text.startsWith("我习惯") || text.startsWith("我偏好") || text.startsWith("以后")) {
                return Optional.of(change("preference", text));
            }
            return Optional.empty();
        } catch (ClientException invalid) {
            return Optional.empty();
        }
    }
}
