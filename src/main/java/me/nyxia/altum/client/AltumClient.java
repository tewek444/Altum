package me.nyxia.altum.client;

import me.nyxia.altum.block.ModBlocks;
import net.minecraft.client.renderer.Sheets;
import net.neoforged.bus.api.IEventBus;
import net.neoforged.fml.event.lifecycle.FMLClientSetupEvent;

/** Client-only setup. */
public final class AltumClient {
    private AltumClient() {}

    public static void register(IEventBus modBus, net.neoforged.fml.ModContainer container) {
        container.registerExtensionPoint(net.neoforged.neoforge.client.gui.IConfigScreenFactory.class,
                (net.neoforged.neoforge.client.gui.IConfigScreenFactory) (mod, parent) -> new AltumConfigScreen(parent));
        modBus.addListener((net.neoforged.neoforge.client.event.RegisterPresetEditorsEvent event) ->
                event.register(me.nyxia.altum.worldgen.RuntimeWorldgen.PRESET, WorldEditor::creation));
        net.neoforged.neoforge.common.NeoForge.EVENT_BUS.addListener(
                (net.neoforged.neoforge.client.event.RegisterClientCommandsEvent event) ->
                        event.getDispatcher().register(net.minecraft.commands.Commands.literal("altum")
                                .then(net.minecraft.commands.Commands.literal("settings").executes(context -> {
                                    var mc = net.minecraft.client.Minecraft.getInstance();
                                    mc.tell(() -> mc.setScreen(new AltumConfigScreen(null)));
                                    return 1;
                                }))));
        modBus.addListener(AltumClient::setup);
        AtchafalayaFog.register(net.neoforged.neoforge.common.NeoForge.EVENT_BUS);
        // Another server knows nothing of Altum's snow line: back to vanilla when leaving one.
        net.neoforged.neoforge.common.NeoForge.EVENT_BUS.addListener((net.neoforged.neoforge.client.event.ClientPlayerNetworkEvent.LoggingOut event) -> {
            ClientSettings.clear();
            me.nyxia.altum.worldgen.SnowLine.start = me.nyxia.altum.worldgen.SnowLine.VANILLA;
        });
        modBus.addListener((net.neoforged.neoforge.client.event.EntityRenderersEvent.RegisterRenderers event) -> event.registerBlockEntityRenderer(
                me.nyxia.altum.block.Masonry.WICKER_BASKET_ENTITY.get(), WickerBasketRenderer::new));
        net.neoforged.neoforge.common.NeoForge.EVENT_BUS.addListener(DebugOverlay::onDebugText);
        net.neoforged.neoforge.common.NeoForge.EVENT_BUS.addListener(LodReceiver::onLogin);
        net.neoforged.neoforge.common.NeoForge.EVENT_BUS.addListener(LodReceiver::onTick);
        net.neoforged.neoforge.common.NeoForge.EVENT_BUS.addListener(CreativeTabSections::onTooltip);
    }

    /** Closes the game like the quit button (used by the automatic benchmark). */
    public static void quit() {
        var mc = net.minecraft.client.Minecraft.getInstance();
        mc.execute(mc::stop);
    }

    private static void setup(FMLClientSetupEvent event) {
        // Sign and hanging sign textures of the willow wood type.
        event.enqueueWork(() -> Sheets.addWoodType(ModBlocks.WILLOW_TYPE));
    }
}
