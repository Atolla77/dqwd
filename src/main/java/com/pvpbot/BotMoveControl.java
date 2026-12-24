package com.pvpbot;

import net.minecraft.world.entity.Mob;
import net.minecraft.world.entity.ai.attributes.Attributes;
import net.minecraft.world.entity.ai.control.MoveControl;

/**
 * Movement that behaves like a player's.
 *
 * Vanilla mobs have two different "input strengths": path following (MOVE_TO) feeds the walking input with the
 * speed attribute itself (a tiny number), while strafing feeds a full-strength input. With the old setup the bot
 * crawled while chasing and suddenly became 3-4x faster as soon as it started circling its target. Here both modes
 * use a full-strength input, so the speed is always "speed attribute x sprint bonus" - the same as a player.
 * Vanilla's strafe also forced the mob to run straight ahead when a wall or ledge was next to it; that is gone too.
 */
public class BotMoveControl extends MoveControl {
    private boolean strafing;
    private float strafeForward;
    private float strafeRight;
    private double strafeSpeed = 1.0D;

    public BotMoveControl(Mob mob) {
        super(mob);
    }

    public void strafeAt(float forward, float right, double speed) {
        this.strafing = true;
        this.strafeForward = forward;
        this.strafeRight = right;
        this.strafeSpeed = speed;
    }

    @Override
    public void tick() {
        if (this.strafing) {
            this.strafing = false;
            this.operation = MoveControl.Operation.WAIT;
            this.mob.setSpeed((float) (this.strafeSpeed * this.mob.getAttributeValue(Attributes.MOVEMENT_SPEED)));
            this.mob.setZza(this.strafeForward);
            this.mob.setXxa(this.strafeRight);
            return;
        }

        boolean moveTo = this.operation == MoveControl.Operation.MOVE_TO;
        boolean jumping = this.operation == MoveControl.Operation.JUMPING;
        double dx = this.wantedX - this.mob.getX();
        double dy = this.wantedY - this.mob.getY();
        double dz = this.wantedZ - this.mob.getZ();
        boolean arrived = dx * dx + dy * dy + dz * dz < 2.5000003E-7D;

        super.tick();

        if ((moveTo && !arrived) || jumping) {
            this.mob.setZza(1.0F);
        }
    }
}
