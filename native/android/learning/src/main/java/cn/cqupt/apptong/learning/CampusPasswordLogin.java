package cn.cqupt.apptong.learning;

import android.util.Base64;

import java.io.IOException;
import java.net.URI;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.SecureRandom;
import java.util.LinkedHashMap;
import java.util.Locale;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import javax.crypto.Cipher;
import javax.crypto.spec.IvParameterSpec;
import javax.crypto.spec.SecretKeySpec;

final class CampusPasswordLogin {
    private static final Pattern FORM = Pattern.compile("<form\\b([^>]*)>(.*?)</form\\s*>",
        Pattern.CASE_INSENSITIVE | Pattern.DOTALL);
    private static final Pattern INPUT = Pattern.compile("<input\\b([^>]*)>", Pattern.CASE_INSENSITIVE);
    private static final Pattern ATTRIBUTE = Pattern.compile(
        "([\\w:-]+)(?:\\s*=\\s*(?:\"([^\"]*)\"|'([^']*)'|([^\\s\"'=<>]+)))?");
    private static final String RANDOM_CHARS = "ABCDEFGHJKMNPQRSTWXYZabcdefhijkmnprstwxyz2345678";
    private static final SecureRandom RANDOM = new SecureRandom();

    static final class Rejected extends Exception {
        Rejected(String message) {
            super(message);
        }
    }

    private CampusPasswordLogin() {}

    static LearningHttp signIn(String username, String password) throws IOException, Rejected {
        LearningHttp http = new LearningHttp();
        LearningHttp.Response page = http.followLogin(http.get(LearningHttp.LMS_ORIGIN.resolve("/login"), false));
        if (page.status != 200 || !LearningHttp.isCasLogin(page.url)) {
            throw new Rejected("学校未返回账号密码登录表单，请重试。");
        }
        LearningHttp.Response submitted = submit(http, page, username, password);
        if (submitted.status == 307 || submitted.status == 308) {
            throw new Rejected("学校认证提交地址已变化，请重试。");
        }
        LearningHttp.Response result = http.followLogin(submitted);
        if (LearningHttp.CAS_ORIGIN.getHost().equals(result.url.getHost()) || result.status == 401 || result.status == 403) {
            throw new Rejected("学校未通过账号密码登录，请检查后重试。");
        }
        if (result.status != 200 || !LearningHttp.LMS_ORIGIN.getHost().equals(result.url.getHost())) {
            throw new Rejected("学校认证未回到学在重邮，请重试。");
        }
        return http;
    }

    private static LearningHttp.Response submit(LearningHttp http, LearningHttp.Response page, String username, String password)
        throws IOException, Rejected {
        Matcher forms = FORM.matcher(page.text());
        while (forms.find()) {
            Map<String, String> form = attributes(forms.group(1));
            if (!"pwdFromId".equals(form.get("id"))) continue;
            String formAction = form.get("action");
            URI action = formAction == null ? page.url : page.url.resolve(formAction);
            if (!"post".equalsIgnoreCase(form.get("method")) || !LearningHttp.isCasLogin(action)) break;

            Map<String, String> fields = new LinkedHashMap<>();
            String salt = "";
            Matcher inputs = INPUT.matcher(forms.group(2));
            while (inputs.find()) {
                Map<String, String> input = attributes(inputs.group(1));
                if (!"hidden".equalsIgnoreCase(input.get("type")) || input.containsKey("disabled")) continue;
                String value = input.get("value");
                if (value == null) value = "";
                if ("pwdEncryptSalt".equals(input.get("id"))) salt = value;
                if (input.containsKey("name")) fields.put(input.get("name"), value);
            }
            String execution = fields.get("execution");
            if (execution == null || execution.isEmpty() || salt.trim().isEmpty()) break;
            fields.put("username", username);
            fields.put("password", encrypt(password, salt.trim()));
            return http.postLogin(action.getRawQuery() == null ? page.url : action, encode(fields));
        }
        throw new Rejected("学校登录参数暂不可用，请重试。");
    }

    private static Map<String, String> attributes(String tag) {
        Map<String, String> attributes = new LinkedHashMap<>();
        Matcher matcher = ATTRIBUTE.matcher(tag);
        while (matcher.find()) {
            String value = "";
            for (int group = 2; group <= 4; group++) {
                if (matcher.group(group) != null) value = matcher.group(group);
            }
            attributes.put(matcher.group(1).toLowerCase(Locale.ROOT),
                value.replace("&quot;", "\"").replace("&#39;", "'").replace("&amp;", "&"));
        }
        return attributes;
    }

    private static String encode(Map<String, String> fields) throws IOException {
        StringBuilder body = new StringBuilder();
        for (Map.Entry<String, String> field : fields.entrySet()) {
            if (body.length() > 0) body.append('&');
            body.append(URLEncoder.encode(field.getKey(), "UTF-8")).append('=')
                .append(URLEncoder.encode(field.getValue(), "UTF-8"));
        }
        return body.toString();
    }

    private static String encrypt(String password, String salt) throws Rejected {
        try {
            // CAS uses a 64-character prefix so the initial CBC block contains random data.
            Cipher cipher = Cipher.getInstance("AES/CBC/PKCS5Padding");
            cipher.init(Cipher.ENCRYPT_MODE, new SecretKeySpec(salt.getBytes(StandardCharsets.UTF_8), "AES"),
                new IvParameterSpec(randomString(16).getBytes(StandardCharsets.UTF_8)));
            byte[] data = (randomString(64) + password).getBytes(StandardCharsets.UTF_8);
            return Base64.encodeToString(cipher.doFinal(data), Base64.NO_WRAP);
        } catch (GeneralSecurityException e) {
            throw new Rejected("学校登录加密参数暂不可用，请重试。");
        }
    }

    private static String randomString(int length) {
        StringBuilder value = new StringBuilder(length);
        for (int index = 0; index < length; index++) {
            value.append(RANDOM_CHARS.charAt(RANDOM.nextInt(RANDOM_CHARS.length())));
        }
        return value.toString();
    }
}
