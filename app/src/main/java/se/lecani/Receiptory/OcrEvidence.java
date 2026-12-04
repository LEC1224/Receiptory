package se.lecani.Receiptory;

/** One observed word and the mapping from its OCR pass back to the upright photo. */
final class OcrEvidence {
    final String rawText;
    final String passName;
    final int passId;
    final int blockId;
    final int lineId;
    final int tokenId;
    final float confidence;
    private final float[] rawPolygon;
    private final Transform transform;

    OcrEvidence(String rawText, String passName, int passId, int blockId, int lineId,
                int tokenId, float confidence, float[] rawPolygon, Transform transform) {
        this.rawText = rawText;
        this.passName = passName;
        this.passId = passId;
        this.blockId = blockId;
        this.lineId = lineId;
        this.tokenId = tokenId;
        this.confidence = confidence;
        this.rawPolygon = rawPolygon.clone();
        this.transform = transform;
    }

    float[] rawPolygon() {
        return rawPolygon.clone();
    }

    float[] sourcePolygon() {
        float[] points = rawPolygon();
        transform.map(points);
        for (int i = 0; i < points.length; i += 2) {
            points[i] = Math.max(0, Math.min(1, points[i] / transform.sourceWidth));
            points[i + 1] = Math.max(0, Math.min(1, points[i + 1] / transform.sourceHeight));
        }
        return points;
    }

    ScanEvidence scanEvidence() {
        return new ScanEvidence(rawText, passName, sourcePolygon(),
                Float.isNaN(confidence) ? null : confidence);
    }

    /** The nine entries of the inverse image transform, shared by all words in a pass. */
    static final class Transform {
        private final float[] matrix;
        private final int sourceWidth;
        private final int sourceHeight;

        Transform(float[] matrix, int sourceWidth, int sourceHeight) {
            this.matrix = matrix.clone();
            this.sourceWidth = sourceWidth;
            this.sourceHeight = sourceHeight;
        }

        void map(float[] points) {
            for (int i = 0; i < points.length; i += 2) {
                float x = points[i], y = points[i + 1];
                float w = matrix[6] * x + matrix[7] * y + matrix[8];
                points[i] = (matrix[0] * x + matrix[1] * y + matrix[2]) / w;
                points[i + 1] = (matrix[3] * x + matrix[4] * y + matrix[5]) / w;
            }
        }
    }
}
