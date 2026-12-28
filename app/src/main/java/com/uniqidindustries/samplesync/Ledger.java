package com.uniqidindustries.samplesync;

/** Remembers per sample, by the hash of its content, what was chosen and whether it was sent. */
public final class Ledger {
    /** Lasting storage: SharedPreferences in the app, a map in the tests. */
    public interface Store {
        String get(String key);
        /** @param value null removes the key */
        void put(String key, String value);
    }
    public enum State { NEW, SENT, SKIPPED }

    private static final String SENT = "sent:", SKIPPED = "skipped", AGAIN = "again:";
    private final Store store;

    public Ledger(Store store) { this.store = store; }

    public State state(String hash) {
        String v = store.get(hash);
        return v == null ? State.NEW : v.startsWith(SENT) ? State.SENT : v.startsWith(SKIPPED) ? State.SKIPPED : State.NEW;
    }

    /** The user's choice or where it was sent; otherwise the guess. */
    public Category category(String hash, Category guess) {
        String v = store.get(hash);
        Category c = v == null ? null : Category.parse(v.substring(v.indexOf(':') + 1));
        return c == null ? guess : c;
    }

    public void choose(String hash, Category c) { store.put(hash, (renewed(hash) ? AGAIN : "") + c.folder()); }
    /** Keeps the category, for when it comes back. */
    public void skip(String hash) {
        Category c = category(hash, null);
        store.put(hash, SKIPPED + (c == null ? "" : ":" + c.folder()));
    }

    public void sent(String hash, Category c) { store.put(hash, SENT + c.folder()); }

    /** The user put this file on the card in this folder, so its name raises no more doubts there. */
    public void settle(Category c, String name, long size) { store.put(settled(c, name, size), "yes"); }
    public boolean isSettled(Category c, String name, long size) { return store.get(settled(c, name, size)) != null; }
    private static String settled(Category c, String name, long size) { return "settled:" + size + ":" + c.folder() + "/" + name; }

    /** Worth looking for on the card: new, or sent according to version 0.2, which didn't store the folder it found. */
    public boolean unplaced(String hash) { return SENT.equals(store.get(hash)) || state(hash) == State.NEW && !renewed(hash); }

    /** Back to the list of new samples, with the folder it had. */
    public void renew(String hash) {
        Category c = category(hash, null);
        store.put(hash, AGAIN + (c == null ? "" : c.folder()));
    }

    /** The user asked to send it again, so finding it on the card doesn't make it "sent". */
    public boolean renewed(String hash) {
        String v = store.get(hash);
        return v != null && v.startsWith(AGAIN);
    }
}
