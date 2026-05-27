package com.codelabchaos.synthoverseer.commands;

import com.codelabchaos.synthoverseer.SynthOverseerPlugin;
import com.codelabchaos.synthoverseer.config.OverseerConfig;
import com.codelabchaos.synthoverseer.llm.ChatRequest;
import com.codelabchaos.synthoverseer.llm.ChatResponse;
import com.codelabchaos.synthoverseer.llm.LlmClient;
import com.codelabchaos.synthoverseer.ui.OverseerPromptPage;
import com.hypixel.hytale.component.Ref;
import com.hypixel.hytale.component.Store;
import com.hypixel.hytale.server.core.Message;
import com.hypixel.hytale.server.core.command.system.CommandContext;
import com.hypixel.hytale.server.core.command.system.basecommands.AbstractWorldCommand;
import com.hypixel.hytale.server.core.entity.entities.Player;
import com.hypixel.hytale.server.core.entity.entities.player.pages.PageManager;
import com.hypixel.hytale.server.core.universe.PlayerRef;
import com.hypixel.hytale.server.core.universe.world.World;
import com.hypixel.hytale.server.core.universe.world.storage.EntityStore;

import javax.annotation.Nonnull;
import java.awt.Color;
import java.util.logging.Level;
import java.util.logging.Logger;

/**
 * {@code /os <prompt>} — sends the player's prompt to the configured LLM and replies in
 * chat. Also supports {@code /os status} to inspect current configuration without making
 * any LLM call.
 *
 * <p>Threading model (per {@code design.md}):
 * <ol>
 *   <li>{@link #execute} runs on the world thread. It validates input, sends the user an
 *       immediate "thinking…" message, then submits the LLM call to the plugin's
 *       {@code Overseer-LLM} executor.</li>
 *   <li>The executor thread builds the prompt and calls {@link LlmClient#chat(ChatRequest)}.</li>
 *   <li>On completion (success or failure), the reply is scheduled back onto the world
 *       thread via {@link World#execute(Runnable)} so any future SDK calls touching world
 *       state stay on the right thread.</li>
 * </ol>
 *
 * <p>Same {@link CommandContext} reference is captured by the closure and used to reply —
 * mirrors {@code SynthCommand}'s pattern for async spawn results.
 */
public class OsCommand extends AbstractWorldCommand {

    private static final Logger LOG = Logger.getLogger(OsCommand.class.getName());

    /**
     * Static system prompt for v0. Future {@code PromptBuilder} (Story 1.2) will turn this
     * into a composable system + context-segment chain.
     */
    private static final String SYSTEM_PROMPT =
            "You are the Overseer, an in-game assistant for a Hytale player. "
                    + "Be helpful and concise. Replies appear in the player's chat, so keep them "
                    + "short (a sentence or two unless the user explicitly asks for more). Do not "
                    + "claim abilities you do not have — you currently cannot read world state, "
                    + "look at inventories, or run server commands.";

    private final SynthOverseerPlugin plugin;

    public OsCommand(@Nonnull SynthOverseerPlugin plugin) {
        super("os", "Ask the Overseer a question");
        this.setAllowsExtraArguments(true);
        this.plugin = plugin;
    }

    @Override
    protected void execute(@Nonnull CommandContext context, @Nonnull World world, @Nonnull Store<EntityStore> store) {
        String fullInput = context.getInputString();
        String[] split = fullInput.trim().split("\\s+", 2);
        String userPrompt = split.length >= 2 ? split[1].trim() : "";

        if (userPrompt.isEmpty()) {
            context.sendMessage(Message.raw("Usage: /os <prompt>  |  /os status").color(Color.YELLOW));
            return;
        }

        if (userPrompt.equalsIgnoreCase("status")) {
            sendStatus(context);
            return;
        }

        if (userPrompt.equalsIgnoreCase("ui")) {
            openPromptUi(context, world, store);
            return;
        }

        OverseerConfig config = plugin.config();
        LlmClient client = plugin.llmClient();
        String model = config.model() != null ? config.model() : "stub";

        // Build the request on the world thread so context providers can safely read components.
        ChatRequest request;
        if (context.isPlayer()) {
            Ref<EntityStore> senderRef = context.senderAsPlayerRef();
            if (senderRef != null && senderRef.isValid()) {
                request = plugin.promptBuilder().build(model, SYSTEM_PROMPT, userPrompt, config, senderRef, store);
            } else {
                request = ChatRequest.singleTurn(model, SYSTEM_PROMPT, userPrompt);
            }
        } else {
            // Non-player sender (RCON, console): no player context to attach.
            request = ChatRequest.singleTurn(model, SYSTEM_PROMPT, userPrompt);
        }

        context.sendMessage(Message.raw("[overseer] thinking…").color(Color.GRAY));

        plugin.executor().submit(() -> {
            try {
                ChatResponse response = client.chat(request);
                world.execute(() -> deliverResponse(context, response));
            } catch (RuntimeException e) {
                LOG.log(Level.WARNING, "Overseer LLM call failed", e);
                world.execute(() -> context.sendMessage(
                        Message.raw("[overseer error] " + e.getMessage()).color(Color.RED)));
            }
        });
    }

    private void deliverResponse(@Nonnull CommandContext context, @Nonnull ChatResponse response) {
        String prefix = response.stub() ? "[overseer stub] " : "[overseer] ";
        Color color = response.stub() ? Color.GRAY : Color.CYAN;
        String content = response.content().isBlank() ? "(empty reply)" : response.content();
        context.sendMessage(Message.raw(prefix + content).color(color));
    }

    private void openPromptUi(@Nonnull CommandContext context, @Nonnull World world, @Nonnull Store<EntityStore> store) {
        if (!context.isPlayer()) {
            context.sendMessage(Message.raw("/os ui requires a player context (run it from in-game chat).").color(Color.YELLOW));
            return;
        }
        Ref<EntityStore> senderRef = context.senderAsPlayerRef();
        if (senderRef == null || !senderRef.isValid()) {
            context.sendMessage(Message.raw("Could not resolve player reference.").color(Color.RED));
            return;
        }
        Player player = store.getComponent(senderRef, Player.getComponentType());
        if (player == null) {
            context.sendMessage(Message.raw("Player component missing on sender.").color(Color.RED));
            return;
        }
        PageManager pages = player.getPageManager();
        if (pages == null) {
            context.sendMessage(Message.raw("PageManager unavailable on this player.").color(Color.RED));
            return;
        }

        PlayerRef playerRefComponent = store.getComponent(senderRef, PlayerRef.getComponentType());
        if (playerRefComponent == null) {
            context.sendMessage(Message.raw("PlayerRef component missing on sender.").color(Color.RED));
            return;
        }
        OverseerPromptPage page = new OverseerPromptPage(playerRefComponent, plugin);
        pages.openCustomPage(senderRef, store, page);
        context.sendMessage(Message.raw("[overseer] opening UI…").color(Color.GRAY));
    }

    private void sendStatus(@Nonnull CommandContext context) {
        OverseerConfig config = plugin.config();
        String mode = config.isStubMode() ? "stub" : "live";
        String baseUrl = config.baseUrl() == null ? "<unset>" : config.baseUrl();
        String model = config.model() == null ? "<unset>" : config.model();
        String apiKey = config.apiKey() == null || config.apiKey().isBlank() ? "<unset>" : "(set)";
        long timeout = config.timeoutMs();

        context.sendMessage(Message.raw("=== SynthOverseer status ===").color(Color.CYAN));
        context.sendMessage(Message.raw("  mode      : " + mode).color(Color.WHITE));
        context.sendMessage(Message.raw("  base-url  : " + baseUrl).color(Color.WHITE));
        context.sendMessage(Message.raw("  model     : " + model).color(Color.WHITE));
        context.sendMessage(Message.raw("  api-key   : " + apiKey).color(Color.WHITE));
        context.sendMessage(Message.raw("  timeout   : " + timeout + "ms").color(Color.WHITE));
        if (!config.contextOverrides().isEmpty()) {
            context.sendMessage(Message.raw("  context overrides:").color(Color.WHITE));
            config.contextOverrides().forEach((name, enabled) -> context.sendMessage(
                    Message.raw("    " + name + " = " + enabled).color(Color.WHITE)));
        }
    }
}
