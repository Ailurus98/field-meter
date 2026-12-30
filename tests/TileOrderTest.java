package app.fieldmeter.tools;

import app.fieldmeter.tools.MainActivity.TileOrder;
import java.util.ArrayList;
import java.util.Arrays;

public class TileOrderTest {
    public static void main(String[] args) {
        String defaults = "0,1,2,3,4,5,6,7";
        if (!new TileOrder(8, "").encode().equals(defaults)) throw new AssertionError("defaults");
        if (!new TileOrder(8, "3,3,-1,x,9,1").encode().equals("3,1,0,2,4,5,6,7"))
            throw new AssertionError("invalid data");
        for (int from = 0; from < 8; from++) {
            for (int to = 0; to < 8; to++) {
                TileOrder order = new TileOrder(8, defaults);
                ArrayList<Integer> expected = new ArrayList<>(Arrays.asList(0,1,2,3,4,5,6,7));
                expected.add(to, expected.remove(from));
                order.move(from, to);
                TileOrder restored = new TileOrder(8, order.encode());
                for (int i = 0; i < 8; i++) {
                    if (restored.ids[i] != expected.get(i)) throw new AssertionError(from + " to " + to);
                }
                restored.move(to, from);
                if (!restored.encode().equals(defaults)) throw new AssertionError("undo");
            }
        }
    }
}
