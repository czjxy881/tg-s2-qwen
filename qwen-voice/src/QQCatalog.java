package local.tgs2.qwenvoice;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.text.Normalizer;
import java.util.Locale;
import java.util.concurrent.TimeUnit;

import okhttp3.Call;
import okhttp3.HttpUrl;
import okhttp3.OkHttpClient;
import okhttp3.Request;

final class QQCatalog {
    private static final OkHttpClient CLIENT = new OkHttpClient.Builder()
        .callTimeout(8, TimeUnit.SECONDS).build();

    static final class Query {
        final String song;
        final String artist;

        Query(String song, String artist) {
            this.song = song;
            this.artist = artist;
        }
    }

    static Call search(Query query) {
        HttpUrl url = HttpUrl.get("https://c.y.qq.com/soso/fcgi-bin/client_search_cp").newBuilder()
            .addQueryParameter("w", (query.song + " " + query.artist).trim()).addQueryParameter("format", "json")
            .addQueryParameter("p", "1").addQueryParameter("n", "12").addQueryParameter("new_json", "1").build();
        return CLIENT.newCall(new Request.Builder().url(url).build());
    }

    static String normalized(String value) {
        return Normalizer.normalize(value, Normalizer.Form.NFKC)
            .toLowerCase(Locale.ROOT).replaceAll("[\\p{Z}\\p{P}\\s]+", "");
    }

    static final class Track {
        final long id;
        final String title;
        final String singer;

        Track(long id, String title, String singer) {
            this.id = id;
            this.title = title;
            this.singer = singer;
        }
    }

    static Track match(String body, Query query) throws JSONException {
        JSONObject response = new JSONObject(body);
        if (response.optInt("code", -1) != 0) return null;
        JSONArray hits = response.getJSONObject("data").getJSONObject("song").getJSONArray("list");
        String wantedTitle = normalized(query.song);
        String wantedArtist = normalized(query.artist);
        for (int i = 0; i < hits.length(); i++) {
            JSONObject item = hits.getJSONObject(i);
            long id = item.optLong("id");
            String title = item.optString("name").trim();
            JSONArray singers = item.optJSONArray("singer");
            if (id <= 0 || title.isEmpty() || singers == null || singers.length() == 0) continue;
            if (!wantedTitle.isEmpty() && !wantedTitle.equals(normalized(title))) continue;
            for (int j = 0; j < singers.length(); j++) {
                String singer = singers.getJSONObject(j).optString("name").trim();
                if (!singer.isEmpty() && (wantedArtist.isEmpty() || wantedArtist.equals(normalized(singer)))) {
                    return new Track(id, title, singer);
                }
            }
        }
        return null;
    }
}
