package se.lecani.Receiptory;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

/** A reading and its location in the upright original photograph. */
final class ScanEvidence {
    final String text;
    final String pass;
    final Float confidence;
    private final float[] polygon;

    ScanEvidence(String text, String pass, float[] polygon, Float confidence) {
        this.text = text == null ? "" : text;
        this.pass = pass == null ? "" : pass;
        this.confidence = confidence != null && Float.isFinite(confidence)
                && confidence >= 0 && confidence <= 1 ? confidence : null;
        this.polygon = validPolygon(polygon) ? polygon.clone() : null;
    }

    float[] polygon() {
        return polygon == null ? null : polygon.clone();
    }

    private static boolean validPolygon(float[] points) {
        if (points == null || points.length != 8) return false;
        for (float point : points) {
            if (!Float.isFinite(point) || point < 0 || point > 1) return false;
        }
        return true;
    }

    JSONObject toJson() throws JSONException {
        JSONObject json = new JSONObject().put("text", text).put("pass", pass);
        if (confidence != null) json.put("confidence", confidence.doubleValue());
        if (polygon != null) {
            JSONArray coordinates = new JSONArray();
            for (float point : polygon) coordinates.put((double) point);
            json.put("polygon", coordinates);
        }
        return json;
    }

    static ScanEvidence fromJson(JSONObject json) {
        JSONArray coordinates = json.optJSONArray("polygon");
        float[] points = null;
        if (coordinates != null && coordinates.length() == 8) {
            points = new float[8];
            for (int i = 0; i < points.length; i++) points[i] = (float) coordinates.optDouble(i);
        }
        return new ScanEvidence(json.optString("text"), json.optString("pass"), points,
                json.has("confidence") ? (float) json.optDouble("confidence") : null);
    }
}
