package cn.cqupt.apptong.learning;

import android.content.Context;
import org.json.JSONException;
import org.json.JSONObject;

import java.io.File;
import java.io.IOException;
import java.net.URI;
import java.util.Objects;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.regex.Pattern;

public final class CampusLearning {
    private static final Pattern API_PATH = Pattern.compile(
        "/api/(profile|my-semesters|my-courses|todos|courses/[0-9]+/homework-activities|radar/rollcalls|course/[0-9]+/student/[0-9]+/rollcalls)"
            + "(\\?[A-Za-z0-9_.,=%&]+)?");
    private static final ExecutorService LOGINS = Executors.newSingleThreadExecutor();
    private static final ExecutorService REQUESTS = Executors.newFixedThreadPool(3);
    private static volatile LearningHttp session;

    private CampusLearning() {}

    public static int version() {
        return 4;
    }

    public static int sportsVersion() {
        return 4;
    }

    public static Future<String> login(String username, String password) {
        return LOGINS.submit(() -> {
            if (username == null || username.trim().isEmpty() || password == null || password.isEmpty()) {
                return reply(400, null, "请输入学号或工号和密码。");
            }
            try {
                LearningHttp candidate = CampusPasswordLogin.signIn(username.trim(), password);
                LearningHttp.Response result = getApi(candidate, "/api/profile");
                if (result.status == 401 || result.status == 403) {
                    return reply(401, null, "学校认证后未建立学在重邮会话，请重试。");
                }
                if (result.status != 200) return reply(result.status, null, null);
                JSONObject data = new JSONObject(result.text());
                JSONObject profile = data.has("profile") ? data.optJSONObject("profile") : data;
                if (profile == null || !profile.optString("id").matches("[0-9]+")) {
                    return reply(401, null, "学在重邮未返回当前用户，请重试。");
                }
                if (Thread.currentThread().isInterrupted()) return reply(0, null, null);
                session = candidate;
                return reply(200, data, null);
            } catch (CampusPasswordLogin.Rejected e) {
                return reply(401, null, e.getMessage());
            } catch (IOException e) {
                return reply(0, null, null);
            } catch (JSONException | IllegalArgumentException e) {
                return reply(502, null, null);
            }
        });
    }

    public static Future<String> get(String path) {
        return REQUESTS.submit(() -> {
            LearningHttp current = session;
            if (current == null) return reply(401, null, null);
            if (path == null || !API_PATH.matcher(path).matches()) return reply(400, null, null);
            try {
                LearningHttp.Response result = getApi(current, path);
                JSONObject data = result.status == 200 ? new JSONObject(result.text()) : null;
                return reply(result.status, data, null);
            } catch (IOException e) {
                return reply(0, null, null);
            } catch (JSONException | IllegalArgumentException e) {
                return reply(502, null, null);
            }
        });
    }

    public static Future<String> sportsGet(String path) {
        return REQUESTS.submit(() -> {
            LearningHttp current = session;
            if (current == null) return reply(401, null, null);
            try {
                JSONObject result = current.sports.get(path);
                return (current == session ? result : new JSONObject().put("status", 401)).toString();
            } catch (IOException e) {
                return reply(0, null, null);
            } catch (JSONException | IllegalArgumentException e) {
                return reply(502, null, null);
            }
        });
    }

    public static Future<String> sportsSubmit(String json) {
        return REQUESTS.submit(() -> {
            LearningHttp current = session;
            if (current == null) return reply(401, null, null);
            try {
                JSONObject result = current.sports.submit(new JSONObject(json));
                return current == session ? result.toString() : reply(0, null, null);
            } catch (IOException e) {
                return reply(0, null, null);
            } catch (JSONException | IllegalArgumentException e) {
                return reply(502, null, null);
            }
        });
    }

    public static Future<String> sportsRecognitionPhoto(Context context, String path) {
        return sportsPhoto(context, path, false);
    }

    public static Future<String> sportsSavedPhoto(Context context, String path) {
        return sportsPhoto(context, path, true);
    }

    private static Future<String> sportsPhoto(Context context, String path, boolean saved) {
        return REQUESTS.submit(() -> {
            LearningHttp current = session;
            if (current == null) return reply(401, null, null);
            try {
                JSONObject result = saved ? current.sports.downloadSavedPhoto(path, context.getCacheDir())
                    : current.sports.downloadPhoto(path, context.getCacheDir());
                if (current == session) return result.toString();
                if (result.getInt("status") == 200) new File(result.getString("data")).delete();
                return reply(401, null, null);
            } catch (IOException | JSONException | IllegalArgumentException e) {
                return reply(502, null, null);
            }
        });
    }

    public static Future<String> sportsRemovePhoto(String name, String term) {
        return REQUESTS.submit(() -> {
            LearningHttp current = session;
            if (current == null) return reply(401, null, null);
            try {
                JSONObject result = current.sports.removePhoto(name, term);
                return current == session ? result.toString() : reply(0, null, null);
            } catch (IOException | JSONException | IllegalArgumentException e) {
                return reply(0, null, null);
            }
        });
    }

    public static Future<String> sportsUploadPhoto(String json) {
        return REQUESTS.submit(() -> {
            LearningHttp current = session;
            if (current == null) return reply(401, null, null);
            try {
                JSONObject result = current.sports.uploadPhoto(new JSONObject(json));
                return current == session ? result.toString() : reply(0, null, null);
            } catch (IOException | JSONException | IllegalArgumentException e) {
                return reply(0, null, null);
            }
        });
    }

    private static LearningHttp.Response getApi(LearningHttp http, String path) throws IOException {
        URI url = LearningHttp.LMS_ORIGIN.resolve(path);
        LearningHttp.Response response = http.get(url, true);
        URI target = response.redirect();
        if (target != null && LearningHttp.schoolUrl(target) && "https".equals(target.getScheme())
            && url.getHost().equals(target.getHost()) && url.getRawPath().equals(target.getRawPath())
            && Objects.equals(url.getRawQuery(), target.getRawQuery())) {
            response = http.get(target, true);
            target = response.redirect();
        }
        if (target != null && LearningHttp.isLoginUrl(target)) {
            return new LearningHttp.Response(response.url, 401, null, response.body);
        }
        return response;
    }

    private static String reply(int status, JSONObject data, String message) throws JSONException {
        return new JSONObject().put("status", status).put("data", data).put("message", message).toString();
    }
}
