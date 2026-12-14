# 디버그 빌드에는 난독화를 적용하지 않는다.
# 릴리스 빌드를 배포할 때 WebView JavaScript 인터페이스나 Car App Service 이름이
# 제거되지 않도록 아래 규칙을 유지한다.
-keep class com.ksj.ytautoplayer.car.** { *; }
-keep class com.ksj.ytautoplayer.player.** { *; }

-dontwarn androidx.car.app.**
