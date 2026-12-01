# JNI entry points are looked up by name.
-keepclasseswithmembernames class * { native <methods>; }
-keep class dev.compy.term.GhosttyTerminal { *; }

# The SSH library picks its ciphers, key exchanges and signatures by class name from a table of
# settings, so nothing in it may be renamed or dropped. What it uses of Bouncy Castle is kept by
# being reached from there; the rest of Bouncy Castle is shrunk away.
-keep class com.jcraft.jsch.** { *; }
# Parts of the library for desktops: system keyrings, agents, Kerberos, Unix sockets, logging.
-dontwarn com.sun.jna.**
-dontwarn org.newsclub.net.unix.**
-dontwarn org.ietf.jgss.**
-dontwarn org.apache.logging.log4j.**
-dontwarn org.slf4j.**
-dontwarn java.lang.foreign.**
-dontwarn javax.naming.**
-dontwarn org.bouncycastle.jsse.**
