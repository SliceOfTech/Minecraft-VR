// Apart from the fake game's library, so that the hook takes these calls for those of another library.
#include <GLES3/gl3.h>
void readScreen(int width, int height, void* out) {
    GLint bound = 0;
    glGetIntegerv(GL_FRAMEBUFFER_BINDING, &bound);
    glBindFramebuffer(GL_FRAMEBUFFER, 0);
    glReadPixels(0, 0, width, height, GL_RGBA, GL_UNSIGNED_BYTE, out);
    glBindFramebuffer(GL_FRAMEBUFFER, bound);
}
