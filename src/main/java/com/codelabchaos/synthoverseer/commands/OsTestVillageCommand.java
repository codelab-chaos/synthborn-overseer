package com.codelabchaos.synthoverseer.commands;

import com.codelabchaos.synthoverseer.SynthOverseerPlugin;
import com.codelabchaos.synthoverseer.tools.Tool;
import com.codelabchaos.synthoverseer.tools.ToolCallContext;
import com.codelabchaos.synthoverseer.tools.creator.village.VillagePlan;
import com.hypixel.hytale.component.Ref;
import com.hypixel.hytale.server.core.Message;
import com.hypixel.hytale.server.core.command.system.CommandContext;
import com.hypixel.hytale.server.core.command.system.basecommands.AbstractWorldCommand;
import com.hypixel.hytale.server.core.modules.entity.component.TransformComponent;
import com.hypixel.hytale.server.core.universe.PlayerRef;
import com.hypixel.hytale.server.core.universe.world.World;
import com.hypixel.hytale.server.core.universe.world.storage.EntityStore;
import com.hypixel.hytale.component.Store;
import org.joml.Vector3d;

import javax.annotation.Nonnull;
import java.awt.Color;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/**
 * {@code /os-test-village <scenario>} — operator/dev shortcut that bypasses the LLM and
 * directly runs the village mechanics pipeline. Builds a canned {@link VillagePlan} from
 * a small set of scenario names, stores it in {@code currentVillageStore} as the calling
 * player's active plan, and dispatches {@code materialize_village} against it.
 *
 * <h2>Why this exists</h2>
 *
 * LLM round-trips cost real money + wall-clock time + non-determinism. To iterate on the
 * mechanics (scan → compile → place → route), a deterministic in-game shortcut is much
 * faster than re-running an LLM conversation every change.
 *
 * <h2>Scenarios</h2>
 *
 * <ul>
 *   <li>{@code hamlet} — central well, main_house, barn (NE), smithy (edge), coop near main_house.
 *       Auto-routed Rubble_Stone paths.</li>
 *   <li>{@code watchpost} — single building at the edge, no central feature, no paths.</li>
 *   <li>{@code dyad} — two buildings at opposite sectors with a central monument.</li>
 *   <li>{@code minimal} — single building at central, no central feature, no paths.</li>
 * </ul>
 *
 * Each scenario uses player position as the anchor and the smallest viable radius. Prefab
 * refs are real Hytale bundled paths (Monuments/Incidental/Grasslands/Houses/...) so the
 * test exercises the actual {@code PrefabStore.getAssetPrefab} path.
 *
 * <h2>Output</h2>
 *
 * Forwards {@code materialize_village}'s JSON response verbatim to chat (truncated for
 * readability). On failure the structured error explains which compile / resolution step
 * went wrong.
 */
public final class OsTestVillageCommand extends AbstractWorldCommand {

    public static final String NAME = "os-test-village";

    private final SynthOverseerPlugin plugin;

    public OsTestVillageCommand(@Nonnull SynthOverseerPlugin plugin) {
        super(NAME, "Run a canned village scenario without the LLM (operator/dev shortcut)");
        this.setAllowsExtraArguments(true);
        this.plugin = plugin;
    }

    @Override
    protected void execute(@Nonnull CommandContext context, @Nonnull World world,
                           @Nonnull Store<EntityStore> store) {
        if (!context.isPlayer()) {
            context.sendMessage(Message.raw("/os-test-village requires a player context.")
                    .color(Color.YELLOW));
            return;
        }
        Ref<EntityStore> playerEntity = context.senderAsPlayerRef();
        if (playerEntity == null || !playerEntity.isValid()) {
            context.sendMessage(Message.raw("Could not resolve player reference.")
                    .color(Color.RED));
            return;
        }

        String input = context.getInputString().trim();
        String[] parts = input.split("\\s+", 2);
        String scenario = parts.length >= 2 ? parts[1].trim().toLowerCase() : "hamlet";

        // Read player position so the village lands here.
        TransformComponent transform = store.getComponent(playerEntity,
                TransformComponent.getComponentType());
        if (transform == null) {
            context.sendMessage(Message.raw("Player has no TransformComponent — cannot anchor village.")
                    .color(Color.RED));
            return;
        }
        Vector3d pos = transform.getPosition();
        int ax = (int) Math.floor(pos.x);
        int ay = (int) Math.floor(pos.y);
        int az = (int) Math.floor(pos.z);

        VillagePlan plan = buildScenario(scenario, ax, ay, az);
        if (plan == null) {
            context.sendMessage(Message.raw("Unknown scenario '" + scenario
                    + "'. Try: hamlet, watchpost, dyad, minimal").color(Color.YELLOW));
            return;
        }

        // Need the player's UUID to put the plan in the store under the right key.
        PlayerRef pr = store.getComponent(playerEntity, PlayerRef.getComponentType());
        if (pr == null || pr.getUuid() == null) {
            context.sendMessage(Message.raw("Caller has no PlayerRef/UUID; cannot store plan.")
                    .color(Color.RED));
            return;
        }
        UUID uuid = pr.getUuid();

        // Stash the plan as this player's active village. materialize_village reads from
        // this store keyed by uuid.
        plugin.currentVillageStore().put(uuid, plan);

        // Look up materialize_village in the tool registry and call it directly. Same code
        // path the LLM-driven flow uses — we just bypass the LLM tool-call dispatch.
        Tool materialize = plugin.toolRegistry().find("materialize_village");
        if (materialize == null) {
            context.sendMessage(Message.raw("materialize_village tool not registered — "
                    + "is the plugin set up correctly?").color(Color.RED));
            return;
        }

        ToolCallContext toolCtx = new ToolCallContext(plugin, playerEntity, store, world);
        context.sendMessage(Message.raw("[test-village] scenario=" + scenario
                + " anchor=(" + ax + "," + ay + "," + az + ") — materialising…")
                .color(Color.GRAY));
        String result;
        try {
            result = materialize.execute(toolCtx, Map.of());
        } catch (Throwable t) {
            context.sendMessage(Message.raw("[test-village] threw: " + t.getMessage())
                    .color(Color.RED));
            return;
        }

        // The tool result is JSON. Echo it raw (truncated) — easier than parsing for v0.
        String trimmed = result.length() > 400 ? result.substring(0, 400) + "…" : result;
        Color color = result.contains("\"ok\":true") ? Color.GREEN : Color.RED;
        context.sendMessage(Message.raw("[test-village] " + trimmed).color(color));
    }

    /** Build a hardcoded {@link VillagePlan} based on the scenario name + player position. */
    private static VillagePlan buildScenario(@Nonnull String scenario, int ax, int ay, int az) {
        return switch (scenario) {
            case "hamlet" -> hamlet(ax, ay, az);
            case "watchpost" -> watchpost(ax, ay, az);
            case "dyad" -> dyad(ax, ay, az);
            case "minimal" -> minimal(ax, ay, az);
            default -> null;
        };
    }

    /**
     * Tudor hamlet: well centre, 4 buildings, auto Rubble_Stone paths. Uses bundled
     * grassland buildings — adjust the prefab refs to match what's actually in your
     * Hytale install if these miss.
     */
    @Nonnull
    private static VillagePlan hamlet(int ax, int ay, int az) {
        return new VillagePlan(
                "test_hamlet",
                "canned Tudor hamlet for mechanics testing",
                new VillagePlan.StyleTheme("Test Hamlet",
                        "Bundled grassland buildings around a stone well.",
                        List.of("rustic", "agrarian", "historical")),
                new int[]{ax, ay, az},
                64,
                new VillagePlan.CentralFeature(VillagePlan.CentralKind.WELL,
                        "Monuments/Incidental/Grasslands/Wells/Well_01"),
                List.of(
                        new VillagePlan.Building("main_house",
                                "Monuments/Incidental/Grasslands/Houses/Plains/Incidental_Grasslands_Plains_001",
                                "central", VillagePlan.Facing.CENTRAL, 16),
                        new VillagePlan.Building("barn",
                                "Monuments/Incidental/Grasslands/Houses/Plains/Incidental_Grasslands_Plains_002",
                                "NE", VillagePlan.Facing.CENTRAL, 16),
                        new VillagePlan.Building("smithy",
                                "Monuments/Incidental/Grasslands/Houses/Plains/Incidental_Grasslands_Plains_003",
                                "edge", VillagePlan.Facing.CENTRAL, 16),
                        new VillagePlan.Building("coop",
                                "Monuments/Incidental/Grasslands/Houses/Plains/Incidental_Grasslands_Plains_004",
                                "main_house", VillagePlan.Facing.CENTRAL, 8)),
                new VillagePlan.Paths(VillagePlan.PathKind.AUTO, "Rubble_Stone"));
    }

    @Nonnull
    private static VillagePlan watchpost(int ax, int ay, int az) {
        return new VillagePlan(
                "test_watchpost",
                "single building at the edge, no central feature",
                new VillagePlan.StyleTheme("Test Watchpost",
                        "Single watch building near the village radius edge.",
                        List.of("military", "fortified")),
                new int[]{ax, ay, az}, 48,
                null,
                List.of(new VillagePlan.Building("watchpost",
                        "Monuments/Incidental/Grasslands/Houses/Plains/Incidental_Grasslands_Plains_001",
                        "edge", VillagePlan.Facing.CENTRAL, 8)),
                null);
    }

    @Nonnull
    private static VillagePlan dyad(int ax, int ay, int az) {
        return new VillagePlan(
                "test_dyad",
                "two buildings opposite a central monument with paths between",
                new VillagePlan.StyleTheme("Test Dyad",
                        "Two buildings + central monument for path-routing inspection.",
                        List.of("historical", "rural")),
                new int[]{ax, ay, az}, 56,
                new VillagePlan.CentralFeature(VillagePlan.CentralKind.MONUMENT,
                        "Monuments/Incidental/Grasslands/Wells/Well_01"),
                List.of(
                        new VillagePlan.Building("north_house",
                                "Monuments/Incidental/Grasslands/Houses/Plains/Incidental_Grasslands_Plains_001",
                                "N", VillagePlan.Facing.CENTRAL, 16),
                        new VillagePlan.Building("south_house",
                                "Monuments/Incidental/Grasslands/Houses/Plains/Incidental_Grasslands_Plains_002",
                                "S", VillagePlan.Facing.CENTRAL, 16)),
                new VillagePlan.Paths(VillagePlan.PathKind.AUTO, "Soil_Pebbles"));
    }

    @Nonnull
    private static VillagePlan minimal(int ax, int ay, int az) {
        return new VillagePlan(
                "test_minimal",
                "single building at central, no paths — smallest viable plan",
                new VillagePlan.StyleTheme("Test Minimal",
                        "Just one building. Smallest viable village for sanity checks.",
                        List.of("minimal")),
                new int[]{ax, ay, az}, 24,
                null,
                List.of(new VillagePlan.Building("only_house",
                        "Monuments/Incidental/Grasslands/Houses/Plains/Incidental_Grasslands_Plains_001",
                        "central", VillagePlan.Facing.CENTRAL, 4)),
                null);
    }
}
