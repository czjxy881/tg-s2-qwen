package local.tgs2.qwenvoice;

import android.content.Context;
import android.content.SharedPreferences;
import android.util.Log;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.io.IOException;
import java.time.DateTimeException;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.TimeUnit;
import java.util.function.Consumer;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import okhttp3.Call;
import okhttp3.Callback;
import okhttp3.HttpUrl;
import okhttp3.Interceptor;
import okhttp3.OkHttpClient;
import okhttp3.Request;
import okhttp3.Response;

final class LocalWeather {
    private static final String PREFS = "weather_location";
    private static final HttpUrl FORECAST = HttpUrl.get("https://historical-forecast-api.open-meteo.com/v1/forecast");
    private static final String FORECAST_FALLBACK_HOST = "api.open-meteo.com";
    private static final Pattern RELATIVE_DAY = Pattern.compile("昨[天日]|今[天日]|明[天日]|(?<!大)后[天日]");
    private static final Pattern WEATHER_WORD = Pattern.compile(
        "天气|气象|预报|气温|温度|温差|体感|湿度|几度|多少度|[升降]温|下[雨雪]|会下吗|降[雨雪]|风[力大向]|空气|带伞|穿(?:衣服|什么|多少)|怎么穿|"
            + "冷|暖|热|晴|多云|有雾|\\b(?:weather|forecast|rain|snow|temperature|wind|umbrella|today|tomorrow|yesterday)\\b",
        Pattern.CASE_INSENSITIVE);
    private static final OkHttpClient CLIENT = new OkHttpClient.Builder()
        .connectTimeout(4, TimeUnit.SECONDS).readTimeout(5, TimeUnit.SECONDS)
        .callTimeout(11, TimeUnit.SECONDS).followRedirects(false)
        .addInterceptor(LocalWeather::requestForecast).build();

    enum Day {
        YESTERDAY("昨天", -1), TODAY("今天", 0), TOMORROW("明天", 1), DAY_AFTER("后天", 2);

        final String label;
        final int offset;

        Day(String label, int offset) {
            this.label = label;
            this.offset = offset;
        }

        static Day parse(String text) {
            for (Day day : values()) {
                if (day.label.equals(text.replace('日', '天'))) return day;
            }
            return null;
        }
    }

    static final class Comparison {
        final Day primary;
        final Day baseline;
        final boolean explicit;

        Comparison(Day primary, Day baseline, boolean explicit) {
            this.primary = primary;
            this.baseline = baseline;
            this.explicit = explicit;
        }
    }

    static boolean requested(String transcript) {
        return WEATHER_WORD.matcher(transcript).find() || RELATIVE_DAY.matcher(transcript).find();
    }

    static Comparison comparison(JSONObject arguments, String transcript) {
        String detail = arguments.optString("detail", "概况");
        if ("空气质量".equals(detail) || "风力".equals(detail)) return null;
        List<Day> mentioned = new ArrayList<>(2);
        Matcher matches = RELATIVE_DAY.matcher(transcript);
        while (matches.find()) {
            Day day = Day.parse(matches.group());
            if (day != null && !mentioned.contains(day)) mentioned.add(day);
        }
        if (mentioned.size() == 2) return new Comparison(mentioned.get(0), mentioned.get(1), true);

        Day primary = Day.parse(arguments.optString("period", "今天"));
        Day baseline = Day.parse(arguments.optString("compare_with"));
        if (primary == null) return null;
        if (baseline != null && baseline != primary) return new Comparison(primary, baseline, true);
        if (!"概况".equals(detail)) return null;
        if (mentioned.size() == 1) primary = mentioned.get(0);
        switch (primary) {
            case YESTERDAY: baseline = Day.TODAY; break;
            case TODAY: baseline = Day.YESTERDAY; break;
            case TOMORROW: baseline = Day.TODAY; break;
            default: baseline = Day.TOMORROW;
        }
        return new Comparison(primary, baseline, false);
    }

    private static Response requestForecast(Interceptor.Chain chain) throws IOException {
        Request request = chain.request();
        try {
            Response response = chain.proceed(request);
            if (response.isSuccessful()) return response;
            response.close();
        } catch (IOException failure) {
            if (chain.call().isCanceled()) throw failure;
        }
        HttpUrl alternate = request.url().newBuilder().host(FORECAST_FALLBACK_HOST).build();
        return chain.proceed(request.newBuilder().url(alternate).build());
    }

    static void configure(Context context, String value) throws JSONException {
        if (value == null || value.length() > 500) throw new IllegalArgumentException("Invalid weather location");
        JSONObject location = new JSONObject(value);
        String name = location.getString("name").trim();
        double latitude = location.getDouble("latitude");
        double longitude = location.getDouble("longitude");
        if (name.isEmpty() || name.length() > 40 || name.matches("(?s).*\\p{Cntrl}.*")
                || !Double.isFinite(latitude) || Math.abs(latitude) > 90
                || !Double.isFinite(longitude) || Math.abs(longitude) > 180) {
            throw new IllegalArgumentException("Invalid weather location");
        }
        if (!settings(context).edit().putString("name", name).putString("latitude", Double.toString(latitude))
                .putString("longitude", Double.toString(longitude)).commit()) {
            throw new IllegalStateException("Weather location could not be saved");
        }
    }

    private static SharedPreferences settings(Context context) {
        return context.getSharedPreferences(PREFS, Context.MODE_PRIVATE);
    }

    static boolean configured(Context context) { return settings(context).contains("name"); }

    static Call compare(Context context, Comparison comparison, Consumer<String> complete) {
        Map<String, ?> location = settings(context).getAll();
        String name = (String) location.get("name");
        if (name == null) return null;
        HttpUrl url = FORECAST.newBuilder().addQueryParameter("latitude", (String) location.get("latitude"))
            .addQueryParameter("longitude", (String) location.get("longitude"))
            .addQueryParameter("timezone", "auto")
            .addQueryParameter("past_days", Integer.toString(
                -Math.min(0, Math.min(comparison.primary.offset, comparison.baseline.offset))))
            .addQueryParameter("forecast_days", Integer.toString(
                1 + Math.max(0, Math.max(comparison.primary.offset, comparison.baseline.offset))))
            .addQueryParameter("daily", "temperature_2m_min,temperature_2m_max,weather_code").build();
        Call request = CLIENT.newCall(new Request.Builder().url(url).build());
        request.enqueue(new Callback() {
            @Override public void onFailure(Call call, IOException failure) {
                if (!call.isCanceled()) {
                    Log.w(WakeService.TAG, "local weather network error: " + failure.getClass().getSimpleName());
                }
                complete.accept(null);
            }

            @Override public void onResponse(Call unused, Response response) {
                String report = null;
                try (Response result = response) {
                    if (result.isSuccessful() && result.body() != null) {
                        JSONObject forecast = new JSONObject(result.body().string());
                        LocalDate today = LocalDate.now(ZoneId.of(forecast.getString("timezone")));
                        report = describe(name, forecast.getJSONObject("daily"), today, comparison);
                    } else {
                        Log.w(WakeService.TAG, "local weather HTTP " + result.code());
                    }
                } catch (IOException | JSONException | DateTimeException unavailable) {
                    Log.w(WakeService.TAG, "local weather data unavailable: " + unavailable.getClass().getSimpleName());
                }
                complete.accept(report);
            }
        });
        return request;
    }

    static String describe(String name, JSONObject daily, LocalDate today, Comparison comparison) throws JSONException {
        Day primary = comparison.primary;
        Day baseline = comparison.baseline;
        Forecast first = new Forecast(daily, today.plusDays(primary.offset));
        String forecast = name + primary.label + first.conditionText()
            + (primary.offset < 0 ? "" : "预计") + first.range() + "。";
        try {
            Forecast second = new Forecast(daily, today.plusDays(baseline.offset));
            String otherWeather = baseline.offset < 0 ? "" : second.conditionText();
            String delta = primary.label + "最高" + difference(first.high - second.high, baseline.label)
                + "，最低" + difference(first.low - second.low, baseline.label) + "。";
            Day adviceDay = primary.offset >= baseline.offset ? primary : baseline;
            Forecast advice = adviceDay == primary ? first : second;
            return forecast + baseline.label + otherWeather + second.range() + "，" + delta
                + (adviceDay == Day.TODAY ? "" : adviceDay.label) + clothing(advice.low, advice.high, advice.weather);
        } catch (JSONException unavailable) {
            return forecast + baseline.label + "的气温暂时查不到，无法比较。"
                + (primary.offset < 0 ? "" : clothing(first.low, first.high, first.weather));
        }
    }

    private static final class Forecast {
        final int low;
        final int high;
        final String weather;

        Forecast(JSONObject daily, LocalDate date) throws JSONException {
            int index = dateIndex(daily.getJSONArray("time"), date);
            low = degrees(daily.getJSONArray("temperature_2m_min"), index);
            high = degrees(daily.getJSONArray("temperature_2m_max"), index);
            if (low > high) throw new JSONException("Invalid temperature range");
            JSONArray conditions = daily.optJSONArray("weather_code");
            weather = condition(conditions == null ? -1 : conditions.optInt(index, -1));
        }

        String range() { return low + "到" + high + "度"; }
        String conditionText() { return weather.isEmpty() ? "" : weather + "，"; }
    }

    private static int dateIndex(JSONArray dates, LocalDate date) throws JSONException {
        for (int index = 0; index < dates.length(); index++) {
            if (date.toString().equals(dates.optString(index))) return index;
        }
        throw new JSONException("Missing local forecast date");
    }

    private static int degrees(JSONArray values, int index) throws JSONException {
        double value = values.getDouble(index);
        if (!Double.isFinite(value) || Math.abs(value) > 90) throw new JSONException("Invalid temperature");
        return (int) Math.round(value);
    }

    private static String difference(int delta, String baseline) {
        if (delta == 0) return "和" + baseline + "持平";
        return "比" + baseline + (delta > 0 ? "高" : "低") + Math.abs(delta) + "度";
    }

    private static String condition(int code) {
        if (code == 0) return "晴";
        if (code == 1 || code == 2) return "多云";
        if (code == 3) return "阴";
        if (code == 45 || code == 48) return "有雾";
        if (code >= 95) return "有雷雨";
        if ((code >= 71 && code <= 77) || code == 85 || code == 86) return "有雪";
        if (code >= 51 && code <= 82) return "有雨";
        return "";
    }

    private static String clothing(int low, int high, String weather) {
        String jacket;
        if (high <= 8) jacket = "出门穿厚外套，注意保暖。";
        else if (low <= 6) jacket = high >= 14 ? "早晚穿厚外套，中午可以减一层。" : "早晚穿厚外套。";
        else if (low <= 13) jacket = high - low >= 8 ? "早晚加件外套，午间可按体感减衣。" : "出门加件外套。";
        else if (low <= 19) jacket = "可以带一件薄外套。";
        else jacket = "穿轻薄透气的衣服。";
        return weather.contains("雨") ? jacket + "出门记得带伞。" : jacket;
    }
}
