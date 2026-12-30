int play(int version, const char* folder);
#include <cstdlib>
int main(int, char** arguments) { return play(atoi(arguments[1]), arguments[2]); }
