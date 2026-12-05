public final class HermesModAction implements u16 {
    private final int kind;
    private final String text;

    public HermesModAction(int kind, String text) {
        this.kind = kind;
        this.text = text;
    }

    @Override
    public Object invoke() {
        HermesBridge.handleAction(kind, text);
        return c6h.a;
    }
}
