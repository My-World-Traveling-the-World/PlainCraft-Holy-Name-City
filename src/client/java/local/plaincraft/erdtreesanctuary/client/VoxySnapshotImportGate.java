package local.plaincraft.erdtreesanctuary.client;

import java.lang.reflect.Method;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Gate that marks a bulk Voxy snapshot import in progress.
 *
 * <p>While active, LOD traffic must stand down: the import is writing thousands of
 * sections through Voxy's storage, and letting LSS stream and decode columns at the same
 * time makes both slower and can leave the imported snapshot interleaved with live data.</p>
 *
 * <h2>How LSS is told (2026-09-20 — no more Mixin)</h2>
 *
 * <p>The LOD transport this instance actually runs is {@code voxy-server-side-fabric.jar},
 * the in-house VSS port under package {@code dev.xantha.vss}. Its
 * {@code dev.xantha.vss.client.cruise.LodHoldGate} is the same two-method public hold API
 * ({@code hold(String)} / {@code release(String)}); this gate forwards its state to it, so
 * VSS stops declaring and decoding for the duration. Both
 * {@code LodRequestManager.tick()} and {@code ClientColumnProcessor} short-circuit on
 * {@code LodHoldGate.lodPaused()}, so one hold covers the request side and the decode side.</p>
 *
 * <p><b>2026-10-31 package correction.</b> This class used to ask for
 * {@code dev.vox.lss.networking.client.LodHoldGate} — the <em>upstream</em> package, which
 * does not exist in this instance (no {@code dev/vox/lss} anywhere in {@code mods}). The
 * class was therefore never found, the hold never happened, and because the failure was
 * swallowed the snapshot import ran against a live LOD pipeline. The resolution failure is
 * now logged at INFO so the next package drift shows up in {@code latest.log}.</p>
 *
 * <p>The forward is done by <b>reflection</b>, deliberately:</p>
 * <ul>
 *   <li>the sanctuary does not take a compile dependency on LSS, so it still builds and
 *       runs on an LSS-free client (the hold is simply skipped);</li>
 *   <li>an LSS version without {@code LodHoldGate} degrades to no hold rather than a
 *       {@code NoClassDefFoundError} at class-init.</li>
 * </ul>
 *
 * <p>This replaced two Mixins ({@code VssColumnProcessorPauseMixin},
 * {@code VssLodRequestPauseMixin}) that injected into LSS's package-private internals.
 * Those could not be maintained across upstream refactors — the bytecode-level contracts
 * they relied on changed in 0.14.0 — whereas the hold API is an intentional surface.</p>
 */
public final class VoxySnapshotImportGate {

    /** Same logger name as {@code SnapshotVoxyImporter}, so gate and import logs stay adjacent. */
    private static final Logger LOGGER = LoggerFactory.getLogger("plaincraft_erdtree_sanctuary/voxy_import");

    /**
     * LOD hold gate of the VSS build actually shipped in this instance.
     *
     * <p>{@code dev.xantha.vss.client.cruise.LodHoldGate} — the port's cruise package, not
     * upstream's {@code dev.vox.lss.networking.client}. Exposes {@code hold(String)},
     * {@code release(String)}, {@code releaseAll()}, {@code active()}, {@code lodPaused()}
     * and {@code describe()}; this gate uses the first two.</p>
     */
    private static final String HOLD_GATE_CLASS = "dev.xantha.vss.client.cruise.LodHoldGate";

    /** Reason string handed to VSS; also the key its hold map is keyed by. */
    private static final String HOLD_REASON = "plaincraft_erdtree_snapshot";

    private static volatile boolean active;

    /** Cached reflective handle to {@code LodHoldGate.hold(String)}, or null when absent. */
    private static Method holdMethod;
    private static Method releaseMethod;
    private static boolean bridgeResolved;

    private VoxySnapshotImportGate() {
    }

    public static boolean active() {
        return active;
    }

    static void setActive(boolean value) {
        active = value;
        notifyLss(value);
    }

    /**
     * Tell LSS to hold (or resume) LOD work.
     *
     * <p>Never throws: a missing or incompatible LSS is a silent no-op, because the
     * sanctuary's own import must not fail over LOD scheduling.</p>
     */
    private static void notifyLss(boolean hold) {
        resolveBridge();
        Method method = hold ? holdMethod : releaseMethod;
        if (method == null) {
            return;
        }
        try {
            method.invoke(null, HOLD_REASON);
        } catch (Throwable failure) {
            // Reflection failures here are non-fatal by design; log once per direction.
            System.out.println("[erdtree] LOD hold " + (hold ? "request" : "release")
                    + " failed (non-fatal): " + failure);
        }
    }

    private static synchronized void resolveBridge() {
        if (bridgeResolved) {
            return;
        }
        bridgeResolved = true;
        try {
            Class<?> gate = Class.forName(HOLD_GATE_CLASS);
            holdMethod = gate.getMethod("hold", String.class);
            releaseMethod = gate.getMethod("release", String.class);
        } catch (Throwable absent) {
            // VSS not installed, or a build without the hold API: run without the bridge.
            // The sanctuary's own gating (this class's `active`) still applies.
            //
            // This used to be a fully silent catch, which is how the wrong package name
            // (dev.vox.lss) went unnoticed for months: every snapshot import ran while LOD
            // kept streaming, and nothing said so. Log at INFO — once per JVM — so the next
            // rename shows up in latest.log without spamming.
            holdMethod = null;
            releaseMethod = null;
            LOGGER.info(
                "[erdtree] VSS LOD hold API not found at {} ({}). Snapshot import will run "
                    + "without pausing VSS streaming/decoding; update HOLD_GATE_CLASS if the "
                    + "VSS package or API changed.",
                HOLD_GATE_CLASS,
                absent.toString()
            );
        }
    }
}
