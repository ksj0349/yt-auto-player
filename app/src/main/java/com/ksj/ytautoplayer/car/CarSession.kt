package com.ksj.ytautoplayer.car

import android.content.Intent
import androidx.car.app.CarContext
import androidx.car.app.Screen
import androidx.car.app.Session
import androidx.car.app.model.Action
import androidx.car.app.model.ActionStrip
import androidx.car.app.model.CarToast
import androidx.car.app.model.ItemList
import androidx.car.app.model.ListTemplate
import androidx.car.app.model.Row
import androidx.car.app.model.Template
import com.ksj.ytautoplayer.R
import com.ksj.ytautoplayer.player.PlayerCommand

/** 차량 화면 세션. 화면 하나만 쓰므로 Screen을 바로 돌려준다. */
class CarSession : Session() {

    override fun onCreateScreen(intent: Intent): Screen = CarScreen(carContext)
}

/**
 * 차량 화면에 보이는 안내/제어 화면.
 *
 * 영상은 차량 화면에 그릴 수 없으므로 재생은 폰에서 하고, 이 화면의 버튼은
 * 브로드캐스트로 폰의 플레이어를 여는 역할을 한다.
 */
private class CarScreen(carContext: CarContext) : Screen(carContext) {

    override fun onGetTemplate(): Template {
        val list = ItemList.Builder()
            .addItem(
                Row.Builder()
                    .setTitle(carContext.getString(R.string.car_row_title))
                    .addText(carContext.getString(R.string.car_row_text))
                    .build()
            )
            .addItem(
                Row.Builder()
                    .setTitle(carContext.getString(R.string.car_row_chat))
                    .addText(carContext.getString(R.string.car_row_chat_text))
                    .build()
            )
            .build()

        val actionStrip = ActionStrip.Builder()
            .addAction(
                Action.Builder()
                    .setTitle(carContext.getString(R.string.car_action_open))
                    .setOnClickListener {
                        PlayerCommand.openPlayer(carContext)
                        CarToast.makeText(
                            carContext,
                            carContext.getString(R.string.car_toast_open),
                            CarToast.LENGTH_SHORT
                        ).show()
                    }
                    .build()
            )
            .addAction(
                Action.Builder()
                    .setTitle(carContext.getString(R.string.car_action_home))
                    .setOnClickListener {
                        PlayerCommand.send(carContext, PlayerCommand.COMMAND_HOME)
                        CarToast.makeText(
                            carContext,
                            carContext.getString(R.string.car_toast_home),
                            CarToast.LENGTH_SHORT
                        ).show()
                    }
                    .build()
            )
            .build()

        return ListTemplate.Builder()
            .setTitle(carContext.getString(R.string.car_screen_title))
            .setHeaderAction(Action.APP_ICON)
            .setSingleList(list)
            .setActionStrip(actionStrip)
            .build()
    }
}
