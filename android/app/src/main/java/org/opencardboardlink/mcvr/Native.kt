package org.opencardboardlink.mcvr

/** The parts of the helper that need C, in input_jni.cpp. */
object Native {
    /** Makes a controller. Returns its file descriptor, or an error number below zero. */
    external fun createPad(name: String): Int
    /** Sends type, code and value of each event. False if that failed. */
    external fun emit(pad: Int, events: IntArray): Boolean
    /** Keeps a controller's events from everyone else. */
    external fun grab(device: Int): Boolean
}
