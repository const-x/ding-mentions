package idv.const_x.dws.mentions.assist;

import java.io.PrintStream;
import java.io.UnsupportedEncodingException;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Scanner;
import java.util.function.Function;

/**
 * 钉钉对话交互 IO 代理。
 */
public class IOProxy {
    public static final int INFO_LEVEL_DEBUG = 0;
    public static final int INFO_LEVEL_INFO = 1;
    public static final int INFO_LEVEL_WARN = 2;
    public static final int INFO_LEVEL_ERROR = 3;

    public interface Inputer {
        String waittingInput(String prompt);
    }

    private final PrintStream out;
    private volatile int level = INFO_LEVEL_INFO;
    private volatile Inputer inputer;

    private IOProxy(PrintStream out) {
        this.out = out == null ? System.out : out;
        this.inputer = prompt -> {
            this.out.print(prompt);
            this.out.flush();
            Scanner scanner = new Scanner(System.in, StandardCharsets.UTF_8.name());
            return scanner.hasNextLine() ? scanner.nextLine() : "";
        };
    }

    public static IOProxy getInstance() {
        return new IOProxy(System.out);
    }

    public static IOProxy getInstance(String encoding, PrintStream out, PrintStream err) {
        if (out != null) {
            return new IOProxy(out);
        }
        try {
            String charset = (encoding == null || encoding.trim().isEmpty())
                    ? StandardCharsets.UTF_8.name() : encoding;
            return new IOProxy(new PrintStream(System.out, true, charset));
        } catch (UnsupportedEncodingException e) {
            return new IOProxy(System.out);
        }
    }

    public IOProxy setLevel(int level) {
        this.level = level;
        return this;
    }

    public void setInputer(Inputer inputer) {
        if (inputer != null) {
            this.inputer = inputer;
        }
    }

    public void println(Object obj) {
        out.println(obj == null ? "null" : String.valueOf(obj));
    }

    public void debug(String message) {
        if (level <= INFO_LEVEL_DEBUG) {
            out.println("[DEBUG] " + message);
        }
    }

    public void info(String message) {
        if (level <= INFO_LEVEL_INFO) {
            out.println("[INFO ] " + message);
        }
    }

    public void warning(String message) {
        if (level <= INFO_LEVEL_WARN) {
            out.println("[WARN ] " + message);
        }
    }

    public void error(String message) {
        if (level <= INFO_LEVEL_ERROR) {
            out.println("[ERROR] " + message);
        }
    }

    public String waittingInput(String msg, String... expectInput) {
        List<String> expects = null;
        String suffix = ": ";
        if (expectInput != null && expectInput.length > 0) {
            expects = new ArrayList<String>(expectInput.length);
            for (String item : expectInput) {
                expects.add(item == null ? "" : item.toUpperCase());
            }
            suffix = "[" + String.join("/", expectInput) + "]: ";
        }
        String prompt = (msg == null ? "" : msg) + suffix;
        while (true) {
            String raw = inputer.waittingInput(prompt);
            String input = raw == null ? "" : raw.trim();
            if (expects != null && !expects.contains(input.toUpperCase())) {
                println("输入非法");
                continue;
            }
            return input;
        }
    }

    public <T> T waittingChoose(Map<String, T> values, String message) {
        if (values == null || values.isEmpty()) {
            return null;
        }
        if (values.size() == 1) {
            return values.values().iterator().next();
        }
        println(message);
        Map<Integer, T> indexed = new LinkedHashMap<Integer, T>();
        int index = 0;
        for (Map.Entry<String, T> entry : values.entrySet()) {
            println(index + ": " + entry.getKey());
            indexed.put(index, entry.getValue());
            index++;
        }
        while (true) {
            String input = waittingInput("请输入对应选项编号,退出请输入-1或回车").trim();
            if ("-1".equals(input) || input.isEmpty()) {
                return null;
            }
            try {
                int chosen = Integer.parseInt(input);
                if (indexed.containsKey(chosen)) {
                    return indexed.get(chosen);
                }
            } catch (NumberFormatException ignored) {
            }
            println("输入非法:" + input);
        }
    }

    public <T> T waittingChoose(Collection<T> values, String message, Function<T, String> function) {
        if (values == null || values.isEmpty()) {
            return null;
        }
        if (values.size() == 1) {
            return values.iterator().next();
        }
        Map<String, T> map = new LinkedHashMap<String, T>();
        for (T value : values) {
            String label = function != null ? function.apply(value) : String.valueOf(value);
            map.put(label, value);
        }
        return waittingChoose(map, message);
    }

    public <T> T waittingChoose(Collection<T> values, String message) {
        return waittingChoose(values, message, null);
    }

    public boolean waittingComfirm(String msg) {
        String input = waittingInput(msg, "Y", "N");
        return Arrays.asList("Y", "y").contains(input);
    }
}
