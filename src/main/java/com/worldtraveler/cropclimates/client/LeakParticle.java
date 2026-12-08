package com.worldtraveler.cropclimates.client;

import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.particle.Particle;
import net.minecraft.client.particle.ParticleProvider;
import net.minecraft.client.particle.ParticleRenderType;
import net.minecraft.client.particle.SpriteSet;
import net.minecraft.client.particle.TextureSheetParticle;
import net.minecraft.core.particles.SimpleParticleType;

/** A white puff marking a greenhouse's leak: it lingers, sinking slowly, and fades at the end. */
public class LeakParticle extends TextureSheetParticle {

    protected LeakParticle(ClientLevel level, double x, double y, double z) {
        super(level, x, y, z, 0.0, 0.0, 0.0);
        float shade = 0.88F + random.nextFloat() * 0.12F;
        setColor(shade, shade, shade);
        this.quadSize *= 1.5F + random.nextFloat() * 0.6F;
        this.xd = (random.nextDouble() - 0.5) * 0.006;
        this.zd = (random.nextDouble() - 0.5) * 0.006;
        this.yd = -0.012 - random.nextDouble() * 0.008;
        this.gravity = 0.0F;
        this.friction = 1.0F;
        this.lifetime = 100 + random.nextInt(40);
    }

    @Override
    public void tick() {
        super.tick();
        this.alpha = Math.clamp(3.0F * (1.0F - (float) age / lifetime), 0.0F, 1.0F);
    }

    @Override
    public ParticleRenderType getRenderType() {
        return ParticleRenderType.PARTICLE_SHEET_TRANSLUCENT;
    }

    public record Provider(SpriteSet sprites) implements ParticleProvider<SimpleParticleType> {
        @Override
        public Particle createParticle(SimpleParticleType type, ClientLevel level, double x, double y, double z,
                                       double xSpeed, double ySpeed, double zSpeed) {
            LeakParticle particle = new LeakParticle(level, x, y, z);
            particle.pickSprite(sprites);
            return particle;
        }
    }
}
