package face;

/** Per-attempt state. Lowercase steps represent partial expressions before the peak. */
public final class Motion {
    private static final java.util.regex.Pattern CHALLENGE =
            java.util.regex.Pattern.compile("N([EMS]N){4}");

    private Motion() {}

    public static String steps(String challenge) {
        var steps = stepsOrNull(challenge);
        if (steps == null) throw new IllegalArgumentException("Invalid motion challenge");
        return steps;
    }

    static String stepsOrNull(String challenge) {
        if (challenge == null || !CHALLENGE.matcher(challenge).matches()) return null;
        var result = new StringBuilder("N");
        for (int i = 1; i < challenge.length(); i += 2) {
            char action = challenge.charAt(i);
            result.append(Character.toLowerCase(action)).append(action).append('N');
        }
        return result.toString();
    }

    record Sample(char step, double x, double y, double span, double eyes, double jaw, double smile) {
        static Sample from(char step, Landmarks.Face face) {
            var s = face.scores();
            var x = face.x();
            var y = face.y();
            return new Sample(step, (x[33] + x[263]) / 2., (y[33] + y[263]) / 2.,
                    Math.hypot(x[33] - x[263], y[33] - y[263]),
                    Math.min(s.get("eyeBlinkLeft"), s.get("eyeBlinkRight")), s.get("jawOpen"),
                    Math.min(s.get("mouthSmileLeft"), s.get("mouthSmileRight")));
        }

        private double level(char action) {
            return switch (Character.toUpperCase(action)) {
                case 'E' -> eyes;
                case 'M' -> jaw;
                case 'S' -> smile;
                default -> throw new IllegalArgumentException();
            };
        }

        String check(Sample previous) {
            if (!(span >= 20)) return "카메라에 조금 더 가까이 오세요";
            if (previous == null) return step == 'N' ? null : "무표정부터 시작하세요";
            double scale = span / previous.span;
            if (!(scale >= .75 && scale <= 1.33
                    && Math.hypot(x - previous.x, y - previous.y) <= .55 * Math.min(span, previous.span)))
                return "얼굴을 이전 위치로 옮기고 거리를 유지하세요";
            if (step == 'N') {
                if ("EMS".indexOf(previous.step) >= 0
                        && previous.level(previous.step) - level(previous.step) >= .08) return null;
                return "표정을 풀고 정면을 보세요";
            }
            char expected = Character.isLowerCase(step) ? 'N' : Character.toLowerCase(step);
            if (previous.step != expected || !(level(step) - previous.level(step) >= .04))
                return "표정을 조금 더 뚜렷하게 만들어 주세요";
            return null;
        }
    }
}
