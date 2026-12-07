package com.ledat.funnel.hook;

import com.ledat.funnel.core.FeatureRegistry;
import com.ledat.funnel.model.FeatureKind;
import com.ledat.funnel.model.HookStatus;
import org.bukkit.Bukkit;
import org.bukkit.entity.Player;
import org.bukkit.plugin.Plugin;

import java.lang.invoke.MethodHandle;
import java.util.concurrent.atomic.AtomicLong;

/**
 * Hooks {@code ShopGUIPlus} post-transactions for shop engagement and PlayerPoints breadcrumb context.
 */
public final class ShopGuiPlusHook implements PluginHook {

    private final AtomicLong triggers = new AtomicLong();

    @Override
    public String id() {
        return "shopgui-plus";
    }

    @Override
    public String pluginName() {
        return "ShopGUIPlus";
    }

    @Override
    public HookStatus install(HookContext ctx) {
        Plugin target = Bukkit.getPluginManager().getPlugin(pluginName());
        if (target == null || !target.isEnabled()) {
            return new HookStatus(id(), pluginName(), HookStatus.State.NOT_INSTALLED, "not enabled", 0L);
        }
        ClassLoader cl = target.getClass().getClassLoader();
        Class<?> evClass = DynamicEventBridge.loadClass(cl, "net.brcdev.shopgui.event.ShopPostTransactionEvent");
        Class<?> resClass = DynamicEventBridge.loadClass(cl, "net.brcdev.shopgui.shop.ShopTransactionResult");

        MethodHandle getResult = DynamicEventBridge.findVirtual(evClass, "getResult", resClass);
        MethodHandle getPlayer = DynamicEventBridge.findVirtual(resClass, "getPlayer", Player.class);
        MethodHandle getTxOutcome = DynamicEventBridge.findAnyVirtual(resClass, "getResult", Enum.class);

        if (getResult == null || getPlayer == null || getTxOutcome == null) {
            return new HookStatus(id(), pluginName(), HookStatus.State.FAILED, "ShopPostTransactionEvent mismatch", 0L);
        }

        boolean ok = ctx.bridge().registerEvent(
                id(), cl, "net.brcdev.shopgui.event.ShopPostTransactionEvent", true, ev -> {
                    try {
                        Object res = getResult.invoke(ev);
                        if (res == null) {
                            return;
                        }
                        Enum<?> outcome = (Enum<?>) getTxOutcome.invoke(res);
                        if (outcome == null) {
                            return;
                        }
                        Player player = (Player) getPlayer.invoke(res);
                        String outcomeName = outcome.name();
                        if ("SUCCESS".equals(outcomeName)) {
                            ctx.runOnPlayerMain(player, p -> {
                                ctx.tracking().setPlayerContext(p, "shop:shopguiplus");
                                ctx.tracking().recordFeature(p, "shop", FeatureKind.ADOPTION, "Mua/Bán Shop");
                                ctx.tracking().markEngaged(p);
                                triggers.incrementAndGet();
                            });
                            return;
                        }
                        String frictionKey = mapFailureFrictionKey(outcomeName);
                        if (frictionKey != null) {
                            ctx.runOnPlayerMain(player, p -> {
                                String ctxTag = frictionKey.substring("friction:".length());
                                ctx.tracking().setPlayerContext(p, ctxTag);
                                ctx.tracking().recordFeature(p, frictionKey, FeatureKind.FRICTION,
                                        FeatureRegistry.defaultDisplayName(frictionKey));
                                triggers.incrementAndGet();
                            });
                        }
                    } catch (Throwable t) {
                        ctx.bridge().warnThrottled(id(), t);
                    }
                }
        );

        return ok
                ? new HookStatus(id(), pluginName(), HookStatus.State.ACTIVE, "ShopPostTransactionEvent (success + failures)", 0L)
                : new HookStatus(id(), pluginName(), HookStatus.State.FAILED, "register failed", 0L);
    }

    private static String mapFailureFrictionKey(String outcomeName) {
        return switch (outcomeName) {
            case "FAILURE_NO_MONEY" -> "friction:shop_no_money";
            case "FAILURE_FULL_INVENTORY" -> "friction:shop_full_inv";
            case "FAILURE_NO_ITEMS" -> "friction:shop_no_items";
            case "FAILURE_PERMISSION_DISABLED" -> "friction:shop_no_perm";
            case "FAILURE_CANCELLED" -> "friction:shop_cancelled";
            default -> null;
        };
    }

    @Override
    public long triggerCount() {
        return triggers.get();
    }
}
