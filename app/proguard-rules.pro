# proguard-rules.pro -- the "keep rules" for R8, the tool that shrinks, renames
# and optimizes the app's compiled code when a release build is made.
#
# Background for someone new to this: R8 reads all of the app's code, throws
# away what nothing calls (shrinking), speeds up what is left (optimizing), and
# gives classes and methods short meaningless names (obfuscating). To decide
# what nothing calls, it follows every call it can SEE in the code. It cannot
# see a call made by NAME at run time (reflection), so it would delete or
# rename the target and the app would crash the moment it tried the call.
# A "keep rule" is a note to R8: "leave this alone, something reaches it by
# name". Everything not named here is shrunk and renamed as normal.
#
# Why this app needs them: the Rust library is reached through UniFFI (generated
# Kotlin) and JNA (the library that loads the Rust .so file and calls into it).
# JNA finds Kotlin classes, fields and methods by name, and the Rust side finds
# some of them by name too, so without these rules a release build can crash on
# the first call into Rust even though the debug build works.
#
# KEEP THIS FILE SMALL. Every broad rule (such as "keep this whole package")
# stops R8 from renaming and trimming that code, and Google Play's "DEX code
# optimization" score drops with it. Only the JNA library and the generated
# bridge package are kept; the app's own screens and logic are not listed on
# purpose, so R8 can shrink them.

# --- JNA (the library that calls into the Rust .so) ---------------------------

# JNA's own code uses java.awt classes for desktop Java only. Android has no
# java.awt, so R8 would otherwise stop the build with a "missing class" error
# for something that is never run on a phone. This tells it to ignore that.
-dontwarn java.awt.*

# JNA's Java classes and the native (C) side of JNA look up each other's
# fields and methods by name (for example `Pointer.peer`), so none of them may
# be renamed or removed. `**` includes sub-packages such as com.sun.jna.ptr.
-keep class com.sun.jna.** { *; }

# Any class that extends a JNA type (our generated `Structure` and `Callback`
# classes) must keep its public members, since JNA reads and writes them by
# name when it passes data to and from Rust.
-keepclassmembers class * extends com.sun.jna.** { public *; }

# --- The UniFFI bridge (generated Kotlin that wraps the Rust functions) -------

# scripts/build-rust.sh writes this package (app/src/main/kotlin/uniffi/
# zerohour_ffi/zerohour_ffi.kt; it is git-ignored and rebuilt each build). JNA
# maps each Kotlin interface method to the Rust function of the same name, and
# the Rust library calls back into these classes by name, so the whole package
# is kept. It is one generated file, so this costs little.
-keep class uniffi.zerohour_ffi.** { *; }

# --- Readable crash reports in the error log ----------------------------------

# R8 renames classes and methods, so a logged stack trace would read
# "at a.b.c(SourceFile:12)". Keeping the file names and line numbers (the
# names stay short, but the numbers survive) lets mapping.txt, which every
# release build writes, turn that back into real names and lines.
-keepattributes SourceFile,LineNumberTable
