package com.ksj.ytautoplayer.car

/**
 * 차량(Android Auto) WEATHER 카테고리 Car App Service (v1.4.0, 기본 활성).
 *
 * 내비게이션 슬롯을 네이버지도·티맵 등에 남겨 두고 Coolwalk 분할화면에서 함께 표시되도록
 * WEATHER 카테고리로 등록한다. 세션·호스트 검증·화면 구조는 [YouTubeCarService] 와 완전히 같다.
 *
 * 매니페스트의 WEATHER 카테고리는 Car App API level 7 이상에서 인식되므로 이 서비스의
 * minCarApiLevel 은 7 이다. [YouTubeCarService](NAVIGATION) 와는 [CarCategory] 가 항상
 * 정확히 하나만 활성화한다.
 */
class YouTubeWeatherCarService : YouTubeCarService()
