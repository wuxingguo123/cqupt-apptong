package cn.cqupt.apptong.learning;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;
import org.json.JSONTokener;

import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URI;
import java.net.URLDecoder;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.util.UUID;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

final class CampusSports {
    private static final String ORIGIN = "http://172.20.2.228";
    private static final String CALLBACK = ORIGIN + "/portal/pages/casLogin/index";
    private static final String TERMS = "/api/fbp/yearTerm/listAll";
    private static final String DICTIONARY = "/api/fbp/dictDetail/cache";
    private static final String TICKET = "/api/oauth/fs/sys/login";
    private static final String SUBMIT_APPEAL = "/api/sunlight/mobile/appeal";
    private static final String UPLOAD_PHOTO = "/api/utils/attach/save";
    private static final String REMOVE_PHOTO = "/api/utils/attach/deleteByAttachName";
    private static final String PHOTO_ORIGIN = "http://172.24.0.22";
    private static final int MAX_PHOTO_BYTES = 10 * 1024 * 1024;
    private static final String RECORD_NO = "[A-Za-z0-9_-]{1,128}";
    private static final String TERM = "[0-9]+(?:-[0-9]+)*";
    private static final Pattern ATTACHMENTS = Pattern.compile("/api/utils/attach/listByServiceNo/" + RECORD_NO);
    private static final Pattern RECOGNITION = Pattern.compile("/api/sunlight/mobile/cameraRecord/listByNo/" + RECORD_NO);
    private static final Pattern RUN_DETAIL = Pattern.compile(
        "/api/sunlight/mobile/sportsResult/" + RECORD_NO + "\\?yearTerm=(" + TERM + ")");
    private static final Pattern RECORDS = Pattern.compile(
        "/api/sunlight/mobile/(?:appeal/listAll\\?appealStatus=[1-4]|sportsResult/list\\?sportsType=1)"
            + "(?:&yearTerm=([0-9]+(?:-[0-9]+)*))?");

    private final LearningHttp campus;
    private String token;

    CampusSports(LearningHttp campus) {
        this.campus = campus;
    }

    synchronized JSONObject get(String path) throws IOException, JSONException {
        if (path == null || path.length() >= 240) return response(400, null);
        Matcher matcher = RECORDS.matcher(path);
        Matcher detail = RUN_DETAIL.matcher(path);
        String term = null;
        if (matcher.matches()) term = matcher.group(1);
        else if (detail.matches()) term = detail.group(1);
        else if (!TERMS.equals(path) && !DICTIONARY.equals(path) && !ATTACHMENTS.matcher(path).matches()
            && !RECOGNITION.matcher(path).matches()) {
            return response(400, null);
        }

        for (int attempt = 0; attempt < 2; attempt++) {
            JSONObject loginFailure = ensureToken();
            if (loginFailure != null) return loginFailure;
            JSONObject result = request(path, term, null);
            if (result.getInt("status") != 401) return result;
            token = null;
        }
        return response(401, null);
    }

    synchronized JSONObject submit(JSONObject appeal) throws IOException, JSONException {
        String term = appeal.optString("yearTerm");
        if (term.length() > 24 || !term.matches(TERM) || !appeal.optString("sportsResultRecordNo").matches(RECORD_NO)) {
            return response(400, null).put("message", "无法确认申诉所属记录或学期。");
        }
        JSONObject loginFailure = ensureToken();
        if (loginFailure != null) return loginFailure;
        JSONObject result = request(SUBMIT_APPEAL, term, appeal.toString().getBytes(StandardCharsets.UTF_8));
        if (result.getInt("status") == 401) token = null;
        return result;
    }

    synchronized JSONObject downloadPhoto(String path, File cache) throws IOException, JSONException {
        return downloadPhoto(PHOTO_ORIGIN, path, cache);
    }

    synchronized JSONObject downloadSavedPhoto(String path, File cache) throws IOException, JSONException {
        if (path == null || !path.startsWith("/file/study/")) return response(400, null);
        return downloadPhoto(ORIGIN, path, cache);
    }

    private JSONObject downloadPhoto(String origin, String path, File cache) throws IOException, JSONException {
        if (path == null || path.length() > 6144 || !path.matches("(?:/[A-Za-z0-9_.~!$&'()*+,;=@%-]+)+")) return response(400, null);
        for (String segment : path.substring(1).split("/")) {
            String decoded = URI.create("/" + segment).getPath().substring(1);
            if (decoded.equals(".") || decoded.equals("..") || decoded.matches(".*[\\\\/?#:\\p{Cntrl}].*")) return response(400, null);
        }
        for (int attempt = 0; attempt < 2; attempt++) {
            JSONObject loginFailure = ensureToken();
            if (loginFailure != null) return loginFailure;
            String address = origin + path + "?token=" + URLEncoder.encode(token, "UTF-8");
            HttpURLConnection connection = connect(address);
            try {
                connection.setRequestProperty("Accept", "image/*");
                int status = connection.getResponseCode();
                if (status == 401) {
                    token = null;
                    continue;
                }
                if (status != 200 || connection.getContentLength() > MAX_PHOTO_BYTES) return response(502, null);
                File file = File.createTempFile("cqupt-recognition-", ".jpg", cache);
                boolean keep = false;
                try (InputStream input = connection.getInputStream(); FileOutputStream output = new FileOutputStream(file)) {
                    keep = copyPhoto(input, output) > 0;
                    return keep ? response(200, file.getAbsolutePath()) : response(502, null);
                } finally {
                    if (!keep) file.delete();
                }
            } finally {
                connection.disconnect();
            }
        }
        return response(502, null);
    }

    synchronized JSONObject removePhoto(String name, String term) throws IOException, JSONException {
        if (name == null || name.length() > 2048 || term == null || term.length() > 24 || !term.matches(TERM)) {
            return response(400, null);
        }
        String relative = name.startsWith("/") ? name.substring(1) : name;
        for (String part : relative.split("/", -1)) {
            String decoded = URLDecoder.decode(part.replace("+", "%2B"), "UTF-8");
            if (decoded.isEmpty() || decoded.equals(".") || decoded.equals("..") || decoded.matches(".*[\\\\/?#:\\p{Cntrl}].*")) {
                return response(400, null);
            }
        }
        JSONObject loginFailure = ensureToken();
        if (loginFailure != null) return loginFailure;
        HttpURLConnection connection = connect(ORIGIN + REMOVE_PHOTO + "?attachName=" + URLEncoder.encode(name, "UTF-8"));
        try {
            setSportsHeaders(connection, false, term);
            connection.setRequestProperty("Origin", ORIGIN);
            connection.setRequestMethod("DELETE");
            JSONObject result = readReply(connection, REMOVE_PHOTO);
            if (result.getInt("status") == 401) token = null;
            return result;
        } finally {
            connection.disconnect();
        }
    }

    synchronized JSONObject uploadPhoto(JSONObject photo) throws IOException, JSONException {
        String id = photo.optString("id");
        String term = photo.optString("term");
        String name = photo.optString("name");
        String mimeType = photo.optString("mimeType");
        File file = new File(photo.optString("path"));
        if (!id.matches(RECORD_NO) || term.length() > 24 || !term.matches(TERM)
            || !name.matches("[A-Za-z0-9_.-]{1,80}") || !mimeType.matches("image/(jpeg|png|webp|gif|heic|heif)")
            || !file.isFile() || file.length() <= 0 || file.length() > MAX_PHOTO_BYTES) {
            return response(400, null).put("message", "请选择一张不超过 10 MB 的有效照片。");
        }
        JSONObject loginFailure = ensureToken();
        if (loginFailure != null) return loginFailure;
        String boundary = UUID.randomUUID().toString();
        byte[] prefix = (formField(boundary, "serviceNo", id) + formField(boundary, "serviceName", "阳光体育锻炼申诉")
            + formField(boundary, "resourceId", "sunlight") + "--" + boundary + "\r\n"
            + "Content-Disposition: form-data; name=\"file\"; filename=\"" + name + "\"\r\n"
            + "Content-Type: " + mimeType + "\r\n\r\n").getBytes(StandardCharsets.UTF_8);
        byte[] suffix = ("\r\n--" + boundary + "--\r\n").getBytes(StandardCharsets.UTF_8);
        HttpURLConnection connection = connect(ORIGIN + UPLOAD_PHOTO);
        try {
            setSportsHeaders(connection, false, term);
            connection.setRequestMethod("POST");
            connection.setDoOutput(true);
            connection.setRequestProperty("Origin", ORIGIN);
            connection.setRequestProperty("Content-Type", "multipart/form-data; boundary=" + boundary);
            connection.setFixedLengthStreamingMode(prefix.length + (int) file.length() + suffix.length);
            try (InputStream input = new FileInputStream(file); OutputStream output = connection.getOutputStream()) {
                output.write(prefix);
                copyPhoto(input, output);
                output.write(suffix);
            }
            JSONObject result = readReply(connection, UPLOAD_PHOTO);
            if (result.getInt("status") == 401) token = null;
            return result;
        } finally {
            connection.disconnect();
        }
    }

    private static int copyPhoto(InputStream input, OutputStream output) throws IOException {
        byte[] chunk = new byte[8192];
        int size = 0;
        int length;
        while ((length = input.read(chunk)) != -1) {
            size += length;
            if (size > MAX_PHOTO_BYTES) throw new IOException("Photo exceeds size limit");
            output.write(chunk, 0, length);
        }
        return size;
    }

    private static String formField(String boundary, String name, String value) {
        return "--" + boundary + "\r\nContent-Disposition: form-data; name=\"" + name + "\"\r\n\r\n" + value + "\r\n";
    }

    private JSONObject ensureToken() throws IOException, JSONException {
        if (token != null) return null;
        JSONObject login = signIn();
        if (login.getInt("status") != 200) return login;
        JSONObject data = login.optJSONObject("data");
        String value = data == null ? "" : data.optString("access_token");
        if (!value.matches("[A-Za-z0-9._~+/-]{1,4096}={0,2}")) return response(502, null);
        token = value;
        return null;
    }

    private JSONObject signIn() throws IOException, JSONException {
        URI loginUrl = LearningHttp.CAS_ORIGIN.resolve(LearningHttp.CAS_LOGIN_PATH + "?service="
            + URLEncoder.encode(CALLBACK, "UTF-8"));
        LearningHttp.Response result = campus.get(loginUrl, false);
        URI target = result.redirect();
        if (target == null && (result.status == 200 || result.status == 401 || result.status == 403)) {
            return response(401, null);
        }
        String prefix = CALLBACK + "?ticket=";
        if (target == null || !target.toString().startsWith(prefix) || target.getFragment() != null) {
            return response(502, null);
        }
        String query = target.getQuery();
        if (query == null || !query.matches("ticket=[A-Za-z0-9._~-]{1,512}")) return response(502, null);
        byte[] body = new JSONObject().put("ticket", query.substring("ticket=".length()))
            .toString().getBytes(StandardCharsets.UTF_8);
        return request(TICKET, null, body);
    }

    private JSONObject request(String path, String term, byte[] body) throws IOException, JSONException {
        HttpURLConnection connection = connect(ORIGIN + path);
        try {
            setSportsHeaders(connection, TICKET.equals(path), term);
            if (body != null) {
                connection.setRequestProperty("Origin", ORIGIN);
                connection.setRequestProperty("Content-Type", "application/json; charset=utf-8");
                connection.setRequestMethod("POST");
                connection.setDoOutput(true);
                connection.setFixedLengthStreamingMode(body.length);
                try (OutputStream output = connection.getOutputStream()) {
                    output.write(body);
                }
            }
            return readReply(connection, path);
        } finally {
            connection.disconnect();
        }
    }

    private static HttpURLConnection connect(String address) throws IOException {
        HttpURLConnection connection = (HttpURLConnection) URI.create(address).toURL().openConnection();
        connection.setInstanceFollowRedirects(false);
        connection.setConnectTimeout(8_000);
        connection.setReadTimeout(8_000);
        connection.setUseCaches(false);
        return connection;
    }

    private void setSportsHeaders(HttpURLConnection connection, boolean ticketExchange, String term) {
        connection.setRequestProperty("Accept", "application/json");
        connection.setRequestProperty("X-FS-ORG", "cqupt");
        connection.setRequestProperty("X-FS-TYPE", ticketExchange ? "portal-mobile" : "web-mobile");
        connection.setRequestProperty("Referer", ticketExchange ? CALLBACK : ORIGIN + "/sunlight/");
        if (term != null) connection.setRequestProperty("YEAR-TERM", term);
        if (!ticketExchange) connection.setRequestProperty("Authorization", "Bearer " + token);
    }

    private static JSONObject readReply(HttpURLConnection connection, String path) throws IOException, JSONException {
        int status = connection.getResponseCode();
        if (status == 401) return response(401, null);
        if (status == 204 && REMOVE_PHOTO.equals(path)) return response(200, null);
        if (status != 200 && (status < 400 || status >= 500)) return response(502, null);
        Object parsed = new JSONTokener(new String(LearningHttp.readBody(connection, status), StandardCharsets.UTF_8)).nextValue();
        if (status == 200 && ATTACHMENTS.matcher(path).matches() && (parsed instanceof JSONArray || parsed == JSONObject.NULL)) {
            return response(200, parsed);
        }
        if (!(parsed instanceof JSONObject)) return response(502, null);
        JSONObject result = (JSONObject) parsed;
        String code = result.optString("code");
        if ("40401".equals(code) || "40402".equals(code)) return response(401, null);
        String message = result.optString("msg", "").trim();
        if (status == 200 && ("10200".equals(code) || (UPLOAD_PHOTO.equals(path) && message.matches("/?sunlight/img/[^?#]+")))) {
            return response(200, result.opt("data"));
        }
        return response(502, null).put("message", message.substring(0, Math.min(300, message.length())));
    }

    private static JSONObject response(int status, Object data) throws JSONException {
        return new JSONObject().put("status", status).put("data", data);
    }
}
