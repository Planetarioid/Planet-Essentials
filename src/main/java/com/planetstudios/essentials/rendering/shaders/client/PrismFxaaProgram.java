package com.planetstudios.essentials.rendering.shaders.client;

import com.planetstudios.essentials.rendering.shaders.ShaderBindingLayout;
import com.planetstudios.essentials.rendering.shaders.ShaderProgramSpec;
import com.planetstudios.essentials.rendering.shaders.ShaderStage;

import java.util.List;
import java.util.Map;

/** Built-in, shader-pack-independent FXAA fullscreen program. */
public final class PrismFxaaProgram {
    public static final String ID = "planet:fxaa";
    private static final ShaderProgramSpec SPEC = new ShaderProgramSpec(
            ID,
            Map.of(
                    ShaderStage.VERTEX, """
                            #version 330
                            layout(location = 0) in vec3 Position;
                            out vec2 texCoord;
                            void main() {
                                gl_Position = vec4(Position, 1.0);
                                texCoord = Position.xy * 0.5 + 0.5;
                            }
                            """,
                    ShaderStage.FRAGMENT, """
                            #version 330
                            uniform sampler2D SceneColor;
                            in vec2 texCoord;
                            out vec4 fragColor;

                            float luma(vec3 color) {
                                return dot(color, vec3(0.299, 0.587, 0.114));
                            }

                            void main() {
                                vec2 inverseSize = 1.0 / vec2(textureSize(SceneColor, 0));
                                vec3 rgbM = texture(SceneColor, texCoord).rgb;
                                vec3 rgbNW = texture(SceneColor, texCoord + vec2(-1.0, -1.0) * inverseSize).rgb;
                                vec3 rgbNE = texture(SceneColor, texCoord + vec2( 1.0, -1.0) * inverseSize).rgb;
                                vec3 rgbSW = texture(SceneColor, texCoord + vec2(-1.0,  1.0) * inverseSize).rgb;
                                vec3 rgbSE = texture(SceneColor, texCoord + vec2( 1.0,  1.0) * inverseSize).rgb;

                                float lumaM = luma(rgbM);
                                float lumaMin = min(lumaM, min(min(luma(rgbNW), luma(rgbNE)),
                                        min(luma(rgbSW), luma(rgbSE))));
                                float lumaMax = max(lumaM, max(max(luma(rgbNW), luma(rgbNE)),
                                        max(luma(rgbSW), luma(rgbSE))));
                                vec2 direction;
                                direction.x = -((luma(rgbNW) + luma(rgbNE)) -
                                        (luma(rgbSW) + luma(rgbSE)));
                                direction.y =  ((luma(rgbNW) + luma(rgbSW)) -
                                        (luma(rgbNE) + luma(rgbSE)));

                                float reduce = max((luma(rgbNW) + luma(rgbNE) +
                                        luma(rgbSW) + luma(rgbSE)) * 0.03125, 0.0078125);
                                float reciprocal = 1.0 / (min(abs(direction.x), abs(direction.y)) + reduce);
                                direction = clamp(direction * reciprocal, vec2(-8.0), vec2(8.0)) * inverseSize;

                                vec3 rgbA = 0.5 * (
                                        texture(SceneColor, texCoord + direction * (1.0 / 3.0 - 0.5)).rgb +
                                        texture(SceneColor, texCoord + direction * (2.0 / 3.0 - 0.5)).rgb);
                                vec3 rgbB = rgbA * 0.5 + 0.25 * (
                                        texture(SceneColor, texCoord + direction * -0.5).rgb +
                                        texture(SceneColor, texCoord + direction *  0.5).rgb);
                                float lumaB = luma(rgbB);
                                vec3 result = (lumaB < lumaMin || lumaB > lumaMax) ? rgbA : rgbB;

                                // Keep subpixel blending conservative to preserve Minecraft's pixel-art detail.
                                float edgeContrast = lumaMax - lumaMin;
                                float blend = smoothstep(0.03125, 0.125, edgeContrast);
                                fragColor = vec4(mix(rgbM, result, blend), texture(SceneColor, texCoord).a);
                            }
                            """),
            new ShaderBindingLayout(List.of(), List.of(), List.of("SceneColor")));

    private PrismFxaaProgram() {}

    public static ShaderProgramSpec spec() {
        return SPEC;
    }
}
