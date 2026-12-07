/*
 * Copyright 2017-2023 Jiangdg
 *
 * Licensed under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License.
 * You may obtain a copy of the License at
 *
 *     http://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing, software
 * distributed under the License is distributed on an "AS IS" BASIS,
 * WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
 * See the License for the specific language governing permissions and
 * limitations under the License.
 */
package com.jiangdg.ausbc.callback

/**
 * Result of a "focus on this point" request, see CameraUVC.focusAt().
 * Called on the main thread.
 */
interface IFocusCallBack {
    /** The search for the sharpest focus position started (takes a few seconds). */
    fun onFocusStart()

    /**
     * @param success true if the focus was set
     * @param autoFocusOn true if the camera is in autofocus mode after the request
     * @param message short text for the user
     */
    fun onFocusDone(success: Boolean, autoFocusOn: Boolean, message: String)
}
