package com.worldtraveler.cropclimates.mixin.compat;

import com.mojang.logging.LogUtils;
import net.neoforged.fml.loading.LoadingModList;
import org.objectweb.asm.tree.ClassNode;
import org.slf4j.Logger;
import org.spongepowered.asm.mixin.extensibility.IMixinConfigPlugin;
import org.spongepowered.asm.mixin.extensibility.IMixinInfo;

import java.util.List;
import java.util.Set;

/**
 * Applies the Overweight Farming mixins only when that mod is installed. The
 * mixins are also {@code @Pseudo} with {@code defaultRequire: 0}, so a future
 * Overweight Farming that renames its methods just leaves them unapplied
 * (Mixin logs it) instead of failing the game.
 */
public final class OverweightMixinPlugin implements IMixinConfigPlugin {

    private static final Logger LOGGER = LogUtils.getLogger();
    private boolean present;

    @Override
    public void onLoad(String mixinPackage) {
        present = LoadingModList.get().getModFileById("overweight_farming") != null;
        if (present) {
            LOGGER.info("crop_climates: Overweight Farming found - giants need thriving crops, the straw hat is climate-governed");
        }
    }

    @Override
    public String getRefMapperConfig() {
        return null;
    }

    @Override
    public boolean shouldApplyMixin(String targetClassName, String mixinClassName) {
        return present;
    }

    @Override
    public void acceptTargets(Set<String> myTargets, Set<String> otherTargets) {
    }

    @Override
    public List<String> getMixins() {
        return null;
    }

    @Override
    public void preApply(String targetClassName, ClassNode targetClass, String mixinClassName, IMixinInfo mixinInfo) {
    }

    @Override
    public void postApply(String targetClassName, ClassNode targetClass, String mixinClassName, IMixinInfo mixinInfo) {
    }
}
