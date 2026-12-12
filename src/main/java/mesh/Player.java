package mesh;

public class Player {
    static final float EYE = 0.5f;
    static final float MOVE = 3.5f;
    static final float TURN = 2.6f;
    static final float JUMP_V = 2.8f;
    static final float GRAVITY = 8.0f;
    static final float STEP_UP = 0.55f;
    static final float PITCH_SPEED = 24f;
    private static final int KEY_W = 87;
    private static final int KEY_A = 65;
    private static final int KEY_S = 83;
    private static final int KEY_D = 68;
    private static final int KEY_LEFT = 263;
    private static final int KEY_RIGHT = 262;
    private static final int KEY_UP = 265;
    private static final int KEY_DOWN = 264;
    private static final int KEY_SPACE = 32;

    float x;
    float y;
    float angle;
    float pitch;
    float feetZ;
    float vz;
    boolean onGround;
    private boolean moving;
    private float bobPhase;



    void spawn(World world) {
        x = world.spawnCol() + 0.5f;
        y = world.spawnRow() + 0.5f;
                angle = (float) (Math.PI / 2);
        pitch = 0f;
        feetZ = 0f;
        bobPhase = 0f;
        vz = 0f;
        onGround = true;
        moving = false;

    }

    float eyeZ() {
        float bob = 0f;
        if (onGround && moving) {
            bob = (float) Math.sin(bobPhase) * 0.04f;

        }

        return feetZ + EYE + bob;
    }

    void update(Window window, World world, float dt) {
        if (window.keyPressed(KEY_A) || window.keyPressed(KEY_LEFT)) {
            angle -= TURN * dt;

        }
        if (window.keyPressed(KEY_D) || window.keyPressed(KEY_RIGHT)) {
            angle += TURN * dt;

        }
        if (window.keyPressed(KEY_UP)) {
            pitch += PITCH_SPEED * dt;
        }
        if (window.keyPressed(KEY_DOWN)) {
            pitch -= PITCH_SPEED * dt;
        }

        pitch = Math.max(-30f, Math.min(30f, pitch));
        float forward= 0f;
        if (window.keyPressed(KEY_W)) {
            forward += 1f;
        }

        if (window.keyPressed(KEY_S)) {
            forward -= 1f;
        }
        moving = forward != 0f && onGround;
        if (moving) {
            bobPhase += dt;
        }

        float dx = (float) Math.cos(angle) * forward * MOVE * dt;
        float dy = (float) Math.sin(angle) * forward * MOVE * dt;

        if (canStand(world, x + dx, y)) {
            x += dx;

        }

        if (canStand(world, x, y + dy)) {
            y += dy;
        }

        float ground = world.heightAt(x, y);
        if (onGround) {
            if (ground < feetZ - 0.01f) {
                onGround = false;
                vz = 0f;
            } else {
                feetZ = ground;
                if (window.keyPressed(KEY_SPACE)) {
                    vz = JUMP_V;
                    onGround = false;
                }
            }


        }

        if (!onGround) {
            vz -= GRAVITY * dt;
            feetZ += vz * dt;
            if (vz < 0f && feetZ <= ground) {
                feetZ = ground;
                vz = 0f;
                onGround = true;
            }
        }
    }

    private boolean canStand(World world, float nx, float ny) {
        return world.heightAt(nx, ny) <= feetZ + STEP_UP;
    }
}
