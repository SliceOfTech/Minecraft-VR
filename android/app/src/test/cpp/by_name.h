// Without being linked with OpenGL: asks EGL for each function by its name, or, as Minecraft 1.1.5 does, looks all up in the
// system's library and keeps them in variables.
#pragma once
#ifdef BY_TABLE
#include <dlfcn.h>
decltype(&glAttachShader) table_glAttachShader;
decltype(&glBindAttribLocation) table_glBindAttribLocation;
decltype(&glBindBuffer) table_glBindBuffer;
decltype(&glBindFramebuffer) table_glBindFramebuffer;
decltype(&glBindTexture) table_glBindTexture;
decltype(&glBufferData) table_glBufferData;
decltype(&glClear) table_glClear;
decltype(&glClearColor) table_glClearColor;
decltype(&glCompileShader) table_glCompileShader;
decltype(&glCreateProgram) table_glCreateProgram;
decltype(&glCreateShader) table_glCreateShader;
decltype(&glDisable) table_glDisable;
decltype(&glDrawArrays) table_glDrawArrays;
decltype(&glEnable) table_glEnable;
decltype(&glEnableVertexAttribArray) table_glEnableVertexAttribArray;
decltype(&glFramebufferTexture2D) table_glFramebufferTexture2D;
decltype(&glGenBuffers) table_glGenBuffers;
decltype(&glGenFramebuffers) table_glGenFramebuffers;
decltype(&glGenTextures) table_glGenTextures;
decltype(&glGetError) table_glGetError;
decltype(&glGetIntegerv) table_glGetIntegerv;
decltype(&glGetProgramiv) table_glGetProgramiv;
decltype(&glGetString) table_glGetString;
decltype(&glGetUniformLocation) table_glGetUniformLocation;
decltype(&glIsEnabled) table_glIsEnabled;
decltype(&glLinkProgram) table_glLinkProgram;
decltype(&glReadPixels) table_glReadPixels;
decltype(&glScissor) table_glScissor;
decltype(&glShaderSource) table_glShaderSource;
decltype(&glTexImage2D) table_glTexImage2D;
decltype(&glTexParameteri) table_glTexParameteri;
decltype(&glUniform4f) table_glUniform4f;
decltype(&glUniformMatrix4fv) table_glUniformMatrix4fv;
decltype(&glUseProgram) table_glUseProgram;
decltype(&glVertexAttribPointer) table_glVertexAttribPointer;
decltype(&glViewport) table_glViewport;
static void loadTable() {
    void* system = dlopen("libGLESv2.so.2", RTLD_NOW | RTLD_LOCAL);
    table_glAttachShader = reinterpret_cast<decltype(&glAttachShader)>(dlsym(system, "glAttachShader"));
    table_glBindAttribLocation = reinterpret_cast<decltype(&glBindAttribLocation)>(dlsym(system, "glBindAttribLocation"));
    table_glBindBuffer = reinterpret_cast<decltype(&glBindBuffer)>(dlsym(system, "glBindBuffer"));
    table_glBindFramebuffer = reinterpret_cast<decltype(&glBindFramebuffer)>(dlsym(system, "glBindFramebuffer"));
    table_glBindTexture = reinterpret_cast<decltype(&glBindTexture)>(dlsym(system, "glBindTexture"));
    table_glBufferData = reinterpret_cast<decltype(&glBufferData)>(dlsym(system, "glBufferData"));
    table_glClear = reinterpret_cast<decltype(&glClear)>(dlsym(system, "glClear"));
    table_glClearColor = reinterpret_cast<decltype(&glClearColor)>(dlsym(system, "glClearColor"));
    table_glCompileShader = reinterpret_cast<decltype(&glCompileShader)>(dlsym(system, "glCompileShader"));
    table_glCreateProgram = reinterpret_cast<decltype(&glCreateProgram)>(dlsym(system, "glCreateProgram"));
    table_glCreateShader = reinterpret_cast<decltype(&glCreateShader)>(dlsym(system, "glCreateShader"));
    table_glDisable = reinterpret_cast<decltype(&glDisable)>(dlsym(system, "glDisable"));
    table_glDrawArrays = reinterpret_cast<decltype(&glDrawArrays)>(dlsym(system, "glDrawArrays"));
    table_glEnable = reinterpret_cast<decltype(&glEnable)>(dlsym(system, "glEnable"));
    table_glEnableVertexAttribArray = reinterpret_cast<decltype(&glEnableVertexAttribArray)>(dlsym(system, "glEnableVertexAttribArray"));
    table_glFramebufferTexture2D = reinterpret_cast<decltype(&glFramebufferTexture2D)>(dlsym(system, "glFramebufferTexture2D"));
    table_glGenBuffers = reinterpret_cast<decltype(&glGenBuffers)>(dlsym(system, "glGenBuffers"));
    table_glGenFramebuffers = reinterpret_cast<decltype(&glGenFramebuffers)>(dlsym(system, "glGenFramebuffers"));
    table_glGenTextures = reinterpret_cast<decltype(&glGenTextures)>(dlsym(system, "glGenTextures"));
    table_glGetError = reinterpret_cast<decltype(&glGetError)>(dlsym(system, "glGetError"));
    table_glGetIntegerv = reinterpret_cast<decltype(&glGetIntegerv)>(dlsym(system, "glGetIntegerv"));
    table_glGetProgramiv = reinterpret_cast<decltype(&glGetProgramiv)>(dlsym(system, "glGetProgramiv"));
    table_glGetString = reinterpret_cast<decltype(&glGetString)>(dlsym(system, "glGetString"));
    table_glGetUniformLocation = reinterpret_cast<decltype(&glGetUniformLocation)>(dlsym(system, "glGetUniformLocation"));
    table_glIsEnabled = reinterpret_cast<decltype(&glIsEnabled)>(dlsym(system, "glIsEnabled"));
    table_glLinkProgram = reinterpret_cast<decltype(&glLinkProgram)>(dlsym(system, "glLinkProgram"));
    table_glReadPixels = reinterpret_cast<decltype(&glReadPixels)>(dlsym(system, "glReadPixels"));
    table_glScissor = reinterpret_cast<decltype(&glScissor)>(dlsym(system, "glScissor"));
    table_glShaderSource = reinterpret_cast<decltype(&glShaderSource)>(dlsym(system, "glShaderSource"));
    table_glTexImage2D = reinterpret_cast<decltype(&glTexImage2D)>(dlsym(system, "glTexImage2D"));
    table_glTexParameteri = reinterpret_cast<decltype(&glTexParameteri)>(dlsym(system, "glTexParameteri"));
    table_glUniform4f = reinterpret_cast<decltype(&glUniform4f)>(dlsym(system, "glUniform4f"));
    table_glUniformMatrix4fv = reinterpret_cast<decltype(&glUniformMatrix4fv)>(dlsym(system, "glUniformMatrix4fv"));
    table_glUseProgram = reinterpret_cast<decltype(&glUseProgram)>(dlsym(system, "glUseProgram"));
    table_glVertexAttribPointer = reinterpret_cast<decltype(&glVertexAttribPointer)>(dlsym(system, "glVertexAttribPointer"));
    table_glViewport = reinterpret_cast<decltype(&glViewport)>(dlsym(system, "glViewport"));
}
#define glAttachShader table_glAttachShader
#define glBindAttribLocation table_glBindAttribLocation
#define glBindBuffer table_glBindBuffer
#define glBindFramebuffer table_glBindFramebuffer
#define glBindTexture table_glBindTexture
#define glBufferData table_glBufferData
#define glClear table_glClear
#define glClearColor table_glClearColor
#define glCompileShader table_glCompileShader
#define glCreateProgram table_glCreateProgram
#define glCreateShader table_glCreateShader
#define glDisable table_glDisable
#define glDrawArrays table_glDrawArrays
#define glEnable table_glEnable
#define glEnableVertexAttribArray table_glEnableVertexAttribArray
#define glFramebufferTexture2D table_glFramebufferTexture2D
#define glGenBuffers table_glGenBuffers
#define glGenFramebuffers table_glGenFramebuffers
#define glGenTextures table_glGenTextures
#define glGetError table_glGetError
#define glGetIntegerv table_glGetIntegerv
#define glGetProgramiv table_glGetProgramiv
#define glGetString table_glGetString
#define glGetUniformLocation table_glGetUniformLocation
#define glIsEnabled table_glIsEnabled
#define glLinkProgram table_glLinkProgram
#define glReadPixels table_glReadPixels
#define glScissor table_glScissor
#define glShaderSource table_glShaderSource
#define glTexImage2D table_glTexImage2D
#define glTexParameteri table_glTexParameteri
#define glUniform4f table_glUniform4f
#define glUniformMatrix4fv table_glUniformMatrix4fv
#define glUseProgram table_glUseProgram
#define glVertexAttribPointer table_glVertexAttribPointer
#define glViewport table_glViewport
#else
static void loadTable() {}
#define BY(f) ([]{ static auto named = reinterpret_cast<decltype(&f)>(eglGetProcAddress(#f)); return named; }())
#define glAttachShader BY(glAttachShader)
#define glBindAttribLocation BY(glBindAttribLocation)
#define glBindBuffer BY(glBindBuffer)
#define glBindFramebuffer BY(glBindFramebuffer)
#define glBindTexture BY(glBindTexture)
#define glBufferData BY(glBufferData)
#define glClear BY(glClear)
#define glClearColor BY(glClearColor)
#define glCompileShader BY(glCompileShader)
#define glCreateProgram BY(glCreateProgram)
#define glCreateShader BY(glCreateShader)
#define glDisable BY(glDisable)
#define glDrawArrays BY(glDrawArrays)
#define glEnable BY(glEnable)
#define glEnableVertexAttribArray BY(glEnableVertexAttribArray)
#define glFramebufferTexture2D BY(glFramebufferTexture2D)
#define glGenBuffers BY(glGenBuffers)
#define glGenFramebuffers BY(glGenFramebuffers)
#define glGenTextures BY(glGenTextures)
#define glGetError BY(glGetError)
#define glGetIntegerv BY(glGetIntegerv)
#define glGetProgramiv BY(glGetProgramiv)
#define glGetString BY(glGetString)
#define glGetUniformLocation BY(glGetUniformLocation)
#define glIsEnabled BY(glIsEnabled)
#define glLinkProgram BY(glLinkProgram)
#define glReadPixels BY(glReadPixels)
#define glScissor BY(glScissor)
#define glShaderSource BY(glShaderSource)
#define glTexImage2D BY(glTexImage2D)
#define glTexParameteri BY(glTexParameteri)
#define glUniform4f BY(glUniform4f)
#define glUniformMatrix4fv BY(glUniformMatrix4fv)
#define glUseProgram BY(glUseProgram)
#define glVertexAttribPointer BY(glVertexAttribPointer)
#define glViewport BY(glViewport)
#endif
