package idv.const_x.dws.mentions;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.OutputStream;
import java.io.PrintStream;
import java.io.UnsupportedEncodingException;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.function.Consumer;

final class MentionLogBuffer {
    private static final int MAX_CHARS = 120000;

    private final StringBuilder content = new StringBuilder();
    private final List<Consumer<String>> listeners = new CopyOnWriteArrayList<Consumer<String>>();
    private volatile boolean recording;

    void setRecording(boolean recording) {
        this.recording = recording;
    }

    PrintStream createPrintStream() {
        try {
            return new PrintStream(new LineOutputStream(this), true, "UTF-8");
        } catch (UnsupportedEncodingException e) {
            throw new IllegalStateException(e);
        }
    }

    synchronized String snapshot() {
        return content.toString();
    }

    synchronized void clear() {
        content.setLength(0);
    }

    void addListener(Consumer<String> listener) {
        listeners.add(listener);
    }

    void removeListener(Consumer<String> listener) {
        listeners.remove(listener);
    }

    private void append(String text) {
        if (!recording) return;
        synchronized (this) {
            content.append(text);
            if (content.length() > MAX_CHARS) content.delete(0, content.length() - MAX_CHARS);
        }
        for (Consumer<String> listener : listeners) listener.accept(text);
    }

    private static class LineOutputStream extends OutputStream {
        private final MentionLogBuffer buffer;
        private final ByteArrayOutputStream line = new ByteArrayOutputStream();

        LineOutputStream(MentionLogBuffer buffer) {
            this.buffer = buffer;
        }

        @Override
        public synchronized void write(int value) throws IOException {
            line.write(value);
            if (value == '\n') flushLine();
        }

        @Override
        public synchronized void write(byte[] bytes, int offset, int length) throws IOException {
            for (int i = offset; i < offset + length; i++) write(bytes[i]);
        }

        @Override
        public synchronized void flush() throws IOException {
            flushLine();
        }

        private void flushLine() {
            if (line.size() == 0) return;
            buffer.append(new String(line.toByteArray(), StandardCharsets.UTF_8));
            line.reset();
        }
    }
}
