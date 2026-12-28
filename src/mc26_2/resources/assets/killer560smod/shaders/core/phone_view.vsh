#version 330

out vec2 texCoord;

void main() {
    vec2 uv = vec2((gl_VertexID << 1) & 2, gl_VertexID & 2);
    gl_Position = vec4(uv * 2.0 - 1.0, 0.0, 1.0);
    // Top row first: that is how the encoder reads it.
    texCoord = vec2(uv.x, 1.0 - uv.y);
}
