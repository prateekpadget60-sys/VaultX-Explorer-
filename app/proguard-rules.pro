# The SMB library finds its event handlers and builds its messages by reflection.
-keep class com.hierynomus.** { *; }
-keep class com.rapid7.client.dcerpc.** { *; }
-keep class net.engio.mbassy.** { *; }
# The FTP library picks its listing parser by name.
-keep class org.apache.commons.net.ftp.parser.** { *; }

# Parts of these libraries that Android does not have and FilePitara does not use.
-dontwarn javax.el.**
-dontwarn org.ietf.jgss.**
-dontwarn javax.security.auth.login.**
-dontwarn org.slf4j.impl.**
-dontwarn java.rmi.**
