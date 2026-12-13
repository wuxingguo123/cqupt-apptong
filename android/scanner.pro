# The app uses only ZXing's QR reader. Keep its public Android call sites,
# then let R8 follow the decoder's dependencies within the core jar.
-dontoptimize
-dontobfuscate
-keep class com.google.zxing.qrcode.QRCodeReader { public *; }
-keep class com.google.zxing.PlanarYUVLuminanceSource { public *; }
-keep class com.google.zxing.common.HybridBinarizer { public *; }
-keep class com.google.zxing.common.GlobalHistogramBinarizer { public *; }
-keep class com.google.zxing.BinaryBitmap { public *; }
-keep class com.google.zxing.Result { public *; }
# EnumMap discovers the metadata keys through Enum.getEnumConstants().
-keepclassmembers enum com.google.zxing.** {
    public static **[] values();
    public static ** valueOf(java.lang.String);
}
