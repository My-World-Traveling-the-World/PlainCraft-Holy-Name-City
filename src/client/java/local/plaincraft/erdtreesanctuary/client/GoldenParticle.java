package local.plaincraft.erdtreesanctuary.client;

import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.particle.Particle;
import net.minecraft.client.particle.ParticleProvider;
import net.minecraft.client.particle.ParticleRenderType;
import net.minecraft.client.particle.SpriteSet;
import net.minecraft.client.particle.TextureSheetParticle;
import net.minecraft.core.particles.SimpleParticleType;

final class GoldenParticle extends TextureSheetParticle {
    private final SpriteSet sprites;
    private final Kind kind;
    private final double phase;

    GoldenParticle(ClientLevel level, double x, double y, double z, double velocityX, double velocityY,
                   double velocityZ, SpriteSet sprites, Kind kind) {
        super(level, x, y, z, velocityX, velocityY, velocityZ);
        this.sprites = sprites;
        this.kind = kind;
        this.phase = random.nextDouble() * Math.PI * 2.0;
        this.lifetime = switch (kind) {
            case LEAF -> 150 + random.nextInt(90);
            case MOTE -> 90 + random.nextInt(70);
            case SPARK -> 45 + random.nextInt(35);
            case WISP -> 110 + random.nextInt(90);
        };
        this.quadSize = switch (kind) {
            case LEAF -> 0.13F + random.nextFloat() * 0.15F;
            case MOTE -> 0.08F + random.nextFloat() * 0.12F;
            case SPARK -> 0.06F + random.nextFloat() * 0.08F;
            case WISP -> 0.12F + random.nextFloat() * 0.15F;
        };
        this.gravity = kind == Kind.LEAF ? 0.015F : 0.0F;
        this.friction = kind == Kind.SPARK ? 0.9F : 0.985F;
        this.hasPhysics = false;
        this.setSpriteFromAge(sprites);
    }

    @Override
    public void tick() {
        this.xo = this.x;
        this.yo = this.y;
        this.zo = this.z;
        if (this.age++ >= this.lifetime) {
            this.remove();
            return;
        }
        double curl = Math.sin(this.age * 0.11 + phase);
        double cross = Math.cos(this.age * 0.075 + phase);
        this.xd += curl * (kind == Kind.WISP ? 0.0035 : 0.0015);
        this.zd += cross * (kind == Kind.WISP ? 0.0035 : 0.0015);
        if (kind == Kind.MOTE) this.yd += Math.sin(this.age * 0.08 + phase) * 0.0008;
        if (kind == Kind.SPARK) this.yd += 0.0025;
        this.yd -= this.gravity;
        this.move(this.xd, this.yd, this.zd);
        this.xd *= this.friction;
        this.yd *= this.friction;
        this.zd *= this.friction;
        this.oRoll = this.roll;
        if (kind == Kind.LEAF || kind == Kind.WISP) this.roll += 0.025F + (float)curl * 0.012F;
        this.alpha = Math.min(1.0F, (this.lifetime - this.age) / 18.0F);
        this.setSpriteFromAge(sprites);
    }

    @Override
    public ParticleRenderType getRenderType() {
        return ParticleRenderType.PARTICLE_SHEET_TRANSLUCENT;
    }

    enum Kind { LEAF, MOTE, SPARK, WISP }

    record Provider(SpriteSet sprites, Kind kind) implements ParticleProvider<SimpleParticleType> {
        @Override
        public Particle createParticle(SimpleParticleType type, ClientLevel level, double x, double y, double z,
                                       double velocityX, double velocityY, double velocityZ) {
            return new GoldenParticle(level, x, y, z, velocityX, velocityY, velocityZ, sprites, kind);
        }
    }
}
