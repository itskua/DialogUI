#version 330
#extension GL_ARB_separate_shader_objects : require

#moj_import <minecraft:globals.glsl>

layout(std140) uniform DynamicTransforms {
    mat4 ModelViewMat;
    mat4 TextureMat;
    vec4 ColorModulator;
    vec3 ModelOffset;
};

uniform sampler2D Sampler0;

layout(location = 0) in vec2 texCoord0;
layout(location = 1) in vec4 vertexColor;
layout(location = 2) noperspective in float oathHiddenFooter;
layout(location = 3) flat in int dialogEffect;
layout(location = 4) in vec2 dialogScreenPos;

layout(location = 0) out vec4 fragColor;

vec3 hsv2rgb(vec3 c) {
    vec4 K = vec4(1.0, 2.0 / 3.0, 1.0 / 3.0, 3.0);
    vec3 p = abs(fract(c.xxx + K.xyz) * 6.0 - K.www);
    return c.z * mix(K.xxx, clamp(p - K.xxx, 0.0, 1.0), c.y);
}

void main() {
    if (oathHiddenFooter > 0.999) {
        discard;
    }
    vec4 texSample = texture(Sampler0, texCoord0);
    vec4 color = texSample * vertexColor;
    if (color.a == 0.0) {
        discard;
    }
    if (dialogEffect == 1) {
        float wave = 0.5 + 0.5 * sin((dialogScreenPos.x + dialogScreenPos.y * 0.45) * 0.09 - GameTime * 2400.0);
        float shine = pow(wave, 5.0);
        color.rgb = mix(color.rgb, vec3(1.0), shine * 0.65);
    } else if (dialogEffect == 2) {
        float pulse = 0.72 + 0.34 * (0.5 + 0.5 * sin(GameTime * 1000.0));
        color.rgb = clamp(color.rgb * pulse, 0.0, 1.0);
    } else if (dialogEffect == 3) {
        float hue = fract(GameTime * 180.0 + dialogScreenPos.x * 0.0045);
        color.rgb = texSample.rgb * hsv2rgb(vec3(hue, 0.72, 1.0));
    }
    fragColor = color * ColorModulator;
}
