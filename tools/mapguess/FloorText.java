import com.killer560.hub.livemap.predict.LayoutGuesser.View;

import java.io.BufferedReader;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;

/**
 * Turns shared maps into the floor lines of layouts.txt with the mod's own rule of what counts as a whole floor. Reads one
 * floor a line, "number row row ..." as {@link View#parse} takes it; prints the floor text, or "-" when it is not whole.
 */
public final class FloorText {
    public static void main(String[] args) throws Exception {
        BufferedReader in = new BufferedReader(new InputStreamReader(System.in, StandardCharsets.US_ASCII));
        for (String line; (line = in.readLine()) != null;) {
            String[] p = line.split(" ");
            String text = View.parse(Integer.parseInt(p[0]), java.util.Arrays.copyOfRange(p, 1, p.length), -1).text();
            System.out.println(text == null ? "-" : text);
        }
    }
}
