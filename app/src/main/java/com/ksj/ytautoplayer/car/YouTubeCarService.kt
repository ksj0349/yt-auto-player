package com.ksj.ytautoplayer.car

import androidx.car.app.CarAppService
import androidx.car.app.validation.HostValidator
import androidx.car.app.Session

/**
 * 차량(Android Auto)이 연결하는 Car App Service.
 *
 * 차량 화면에서는 영상을 그릴 수 없으므로, 이 서비스는 안내와 제어 버튼만 제공하고
 * 실제 재생은 폰의 PlayerActivity가 담당한다.
 *
 * HostValidator.ALLOW_ALL_HOSTS_VALIDATOR 는 스토어를 거치지 않고 직접 설치한 빌드를
 * 테스트할 때 필요하다. 정식 배포 시에는 기본 검증기로 되돌리는 것이 좋다.
 *
 * v1.4.0: WEATHER 카테고리의 [YouTubeWeatherCarService] 가 이 클래스를 상속해 같은 세션·
 * 호스트 검증을 쓴다. 이 서비스(NAVIGATION)는 '전체 모드'용이며 기본 비활성이다.
 */
open class YouTubeCarService : CarAppService() {

    override fun createHostValidator(): HostValidator = HostValidator.ALLOW_ALL_HOSTS_VALIDATOR

    override fun onCreateSession(): Session = CarSession()
}
