package Vystorm.vystorm_core.model;

/**
 * An embedded texture.
 *
 * @param name     file name without {@code .png}, lower case, safe for pack paths
 * @param png      PNG bytes
 * @param uvWidth  width of the UV space faces refer to
 * @param uvHeight height of the UV space
 * @since 0.75.0
 */
public record BbTexture(String name, byte[] png, int uvWidth, int uvHeight) {}
