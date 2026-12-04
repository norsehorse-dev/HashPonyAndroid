# HashPony release ProGuard/R8 rules.
# BouncyCastle keeps reflective references to some algorithm classes; keep the
# digest classes we actually use so R8 does not strip them.
-keep class org.bouncycastle.crypto.digests.** { *; }
-dontwarn org.bouncycastle.**

# apksig parses signature blocks through reflection over annotated fields
# (its ASN.1 reader), so R8 must keep those classes, fields and annotations.
-keep class com.android.apksig.** { *; }
-keepattributes RuntimeVisibleAnnotations
-dontwarn com.android.apksig.**
