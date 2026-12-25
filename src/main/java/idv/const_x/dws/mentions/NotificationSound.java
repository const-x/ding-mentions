package idv.const_x.dws.mentions;

import javax.sound.sampled.AudioFormat;
import javax.sound.sampled.AudioSystem;
import javax.sound.sampled.LineUnavailableException;
import javax.sound.sampled.SourceDataLine;

final class NotificationSound {
    private static final int SAMPLE_RATE = 44100;
    private static final AudioFormat FORMAT = new AudioFormat(SAMPLE_RATE, 16, 1, true, false);

    private NotificationSound() { }

    private static final byte[] DING_DONG_SOUND;

    static {

        byte[] sound = new byte[(int) (SAMPLE_RATE * 1.0) * 2];

        // 2. 第一声“叮”
        writeTone(sound, 0.00, 940, 0.22);
        // 3. 第一声“咚”
        writeTone(sound, 0.23, 459.25, 0.15);
        DING_DONG_SOUND = sound;
    }

    static void playDingDong() throws LineUnavailableException {
        SourceDataLine line = AudioSystem.getSourceDataLine(FORMAT);
        try {
            line.open(FORMAT, DING_DONG_SOUND.length);
            line.start();
            line.write(DING_DONG_SOUND, 0, DING_DONG_SOUND.length);
            line.drain();
        } finally {
            line.close();
        }
    }

    private static void writeTone(byte[] sound, double startSeconds, double frequency, double durationSeconds) {
        int start = (int) (startSeconds * SAMPLE_RATE);
        int samples = (int) (durationSeconds * SAMPLE_RATE);

        // 提高音量：从 8000 提升到 30000（接近 16位有符号最大值 32767）
        double maxAmplitude = 32000;
        // 加快起音速度：从 0.01秒 缩短到 0.005秒，声音更干脆
        double attackTime = 0.005;

        for (int i = 0; i < samples; i++) {
            // 音量包络：快速起音，平滑释音
            double envelope = Math.min(1.0, i / (SAMPLE_RATE * attackTime))
                    * Math.min(1.0, (samples - i) / (SAMPLE_RATE * 0.05));

            // 生成基频正弦波
            double baseWave = Math.sin(2 * Math.PI * frequency * i / SAMPLE_RATE);

            // 增加高八度泛音（频率*2，振幅较小），增加声音的穿透力和饱满度
            double harmonicWave = 0.5 * Math.sin(2 * Math.PI * frequency  * i / SAMPLE_RATE);

            // 混合波形并应用包络和最大振幅
            short value = (short) ((baseWave + harmonicWave) * envelope * maxAmplitude);

            int offset = (start + i) * 2;
            sound[offset] = (byte) value;
            sound[offset + 1] = (byte) (value >>> 8);
        }
    }

    public static void main(String[] args) throws LineUnavailableException {
        playDingDong();
    }
}
