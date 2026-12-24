# ML Kit finds its own parts by name at start-up, but its rules don't keep the constructors. Without
# them reading a receipt silently does nothing, and only in the release build.
-keep class * implements com.google.firebase.components.ComponentRegistrar { <init>(); }

# The mail library finds its parts by names written in its own resource files: the connections, the
# readers for each kind of content, and the pieces those are made from.
-keep class org.eclipse.angus.mail.imap.IMAPStore, org.eclipse.angus.mail.imap.IMAPSSLStore { <init>(...); }
-keep class org.eclipse.angus.mail.smtp.SMTPTransport, org.eclipse.angus.mail.smtp.SMTPSSLTransport { <init>(...); }
-keep class * extends jakarta.mail.Provider { <init>(); }
-keep class org.eclipse.angus.mail.handlers.** { <init>(); }
-keep class org.eclipse.angus.mail.util.MailStreamProvider { <init>(); }
-keep class org.eclipse.angus.activation.*RegistryProviderImpl { <init>(); }
# Parts of it that Harpy never uses are written for desktop computers.
-dontwarn java.awt.**
-dontwarn java.beans.**
-dontwarn javax.security.sasl.**
-dontwarn javax.security.auth.callback.**
