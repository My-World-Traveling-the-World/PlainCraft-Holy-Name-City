package local.plaincraft.erdtreesanctuary;

public enum ParticleQuality {
    OFF(0, 20),
    LOW(4, 10),
    MEDIUM(7, 7),
    HIGH(11, 5),
    CINEMATIC(18, 3);

    private final int budget;
    private final int interval;

    ParticleQuality(int budget, int interval) {
        this.budget = budget;
        this.interval = interval;
    }

    public int budget() {
        return budget;
    }

    public int interval() {
        return interval;
    }

    public static ParticleQuality byName(String name) {
        try {
            return valueOf(name.toUpperCase());
        } catch (IllegalArgumentException ignored) {
            return HIGH;
        }
    }
}
