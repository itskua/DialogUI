#version 330
#extension GL_ARB_separate_shader_objects : require

#moj_import <minecraft:globals.glsl>

layout(std140) uniform DynamicTransforms {
    mat4 ModelViewMat;
    mat4 TextureMat;
    vec4 ColorModulator;
    vec3 ModelOffset;
};

layout(std140) uniform Projection {
    mat4 ProjMat;
};

layout(location = 0) in vec3 Position;
layout(location = 1) in vec2 UV0;
layout(location = 2) in vec4 Color;

layout(location = 0) out vec2 texCoord0;
layout(location = 1) out vec4 vertexColor;
layout(location = 2) noperspective out float oathHiddenFooter;
layout(location = 3) flat out int dialogEffect;
layout(location = 4) out vec2 dialogScreenPos;

vec3 dialogEffectPalette(int idx) {
    if (idx == 0)  return vec3(1.000, 1.000, 1.000);
    if (idx == 1)  return vec3(0.961, 0.769, 0.318);
    if (idx == 2)  return vec3(0.298, 0.788, 0.941);
    if (idx == 3)  return vec3(0.322, 0.820, 0.482);
    if (idx == 4)  return vec3(0.694, 0.431, 0.961);
    if (idx == 5)  return vec3(0.878, 0.424, 0.459);
    if (idx == 6)  return vec3(0.941, 0.627, 0.294);
    if (idx == 7)  return vec3(0.486, 0.776, 0.996);
    if (idx == 8)  return vec3(0.957, 0.447, 0.714);
    if (idx == 9)  return vec3(0.639, 0.902, 0.208);
    if (idx == 10) return vec3(0.176, 0.831, 0.749);
    if (idx == 11) return vec3(0.506, 0.549, 0.973);
    if (idx == 12) return vec3(0.796, 0.835, 0.882);
    if (idx == 13) return vec3(0.992, 0.902, 0.541);
    if (idx == 14) return vec3(0.220, 0.741, 0.973);
    return vec3(0.118, 0.161, 0.231);
}

float isDummyFooterCorner(vec2 pos, mat4 proj) {
    if (proj[0][0] <= 0.0 || abs(proj[2][3]) > 0.001) return 0.0;
    float halfWidth = 1.0 / proj[0][0];
    float height = 2.0 / abs(proj[1][1]);
    if (abs(pos.x - halfWidth) > 2.5) return 0.0;
    if (pos.y < height - 34.0 || pos.y > height + 1.0) return 0.0;
    return 1.0;
}

void main() {
    vec4 mvPos = ModelViewMat * vec4(Position, 1.0);
    dialogScreenPos = mvPos.xy;
    ivec3 cInt = ivec3(round(Color.rgb * 255.0));
    if (cInt.r == 254 && cInt.g == 1 && cInt.b >= 0 && cInt.b < 64) {
        dialogEffect = ((cInt.b >> 4) & 3) + 1;
        vertexColor = vec4(dialogEffectPalette(cInt.b & 15), Color.a);
        if (dialogEffect == 4) {
            mvPos.y += sin(GameTime * 1200.0 + mvPos.x * 0.14) * 1.5;
        }
    } else {
        dialogEffect = 0;
        vertexColor = Color;
    }
    gl_Position = ProjMat * mvPos;
    texCoord0 = UV0;
    oathHiddenFooter = isDummyFooterCorner(mvPos.xy, ProjMat);
}
