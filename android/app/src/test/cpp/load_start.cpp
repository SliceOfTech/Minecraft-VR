// Opens the stand-in as Android opens the game: later than the system's own libraries, which are not linked here.
#include <cstdio>
#include <cstdlib>
#include <dlfcn.h>
int main(int, char** arguments) {
    void* game = dlopen(arguments[1], RTLD_NOW | RTLD_LOCAL);
    if (!game) { puts(dlerror()); return 1; }
    auto play = reinterpret_cast<int (*)(int, const char*)>(dlsym(game, "_Z4playiPKc"));
    return play ? play(atoi(arguments[2]), arguments[3]) : 1;
}
