import com.uniqidindustries.samplesync.*;
import java.util.*;

public class LedgerTest {
    static void check(String what, boolean ok) { System.out.println((ok ? "ok   " : "FAIL ") + what); if (!ok) System.exit(1); }
    static Ledger open(Map<String, String> m) {
        return new Ledger(new Ledger.Store() {
            @Override public String get(String k) { return m.get(k); }
            @Override public void put(String k, String v) { if (v == null) m.remove(k); else m.put(k, v); }
        });
    }
    public static void main(String[] a) {
        Map<String, String> disk = new HashMap<>();
        Ledger l = open(disk);
        Category guess = Category.guess("kick.wav"), loop = Category.parse("Loops/Drums");
        check("unknown sample is new, with the guess", l.state("h") == Ledger.State.NEW && l.category("h", guess) == guess);
        l.choose("h", loop);
        check("choice wins and it stays new", l.state("h") == Ledger.State.NEW && l.category("h", guess).folder().equals("Loops/Drums"));
        l.sent("h", l.category("h", guess));
        l = open(disk);
        check("sent stays sent after a restart, whatever is on the card", l.state("h") == Ledger.State.SENT && l.category("h", guess).folder().equals("Loops/Drums"));
        l.renew("h");
        check("send again: new, same folder, marked", l.state("h") == Ledger.State.NEW && l.renewed("h") && l.category("h", guess).folder().equals("Loops/Drums"));
        l.choose("h", guess);
        check("still marked after another choice", l.renewed("h") && l.category("h", null).folder().equals("One Shots/Kicks"));
        l.skip("s");
        check("skipped", l.state("s") == Ledger.State.SKIPPED && l.category("s", guess) == guess);
        l.renew("s");
        check("skipped can come back", l.state("s") == Ledger.State.NEW && l.category("s", guess) == guess);
        disk.put("f", "sent:");
        check("sent by 0.2 without a folder: sent, but looked up again", l.state("f") == Ledger.State.SENT && l.unplaced("f"));
        l.sent("f", loop);
        check("then it has the folder from the card", !l.unplaced("f") && l.category("f", guess).folder().equals("Loops/Drums"));
        l.renew("f");
        check("only new samples that were not asked for again are looked up", l.unplaced("x") && !l.unplaced("f") && !l.unplaced("h"));
        l.choose("k", loop);
        l.skip("k");
        check("skipped with its category", l.state("k") == Ledger.State.SKIPPED && l.category("k", guess).folder().equals("Loops/Drums"));
        l.renew("k");
        check("which it still has when it comes back", l.state("k") == Ledger.State.NEW && l.category("k", guess).folder().equals("Loops/Drums"));
        l.settle(loop, "a.wav", 5);
        l = open(disk);
        check("settled: this file in this folder only", l.isSettled(loop, "a.wav", 5) && !l.isSettled(loop, "a.wav", 6) && !l.isSettled(guess, "a.wav", 5));
        System.out.println("LEDGER PASS");
    }
}
