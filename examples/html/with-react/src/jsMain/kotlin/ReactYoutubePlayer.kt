@file:JsModule("react-lite-youtube-embed")
@file:JsNonModule

import react.*

@JsName("default")
external val reactPlayer: ComponentType<ReactYouTubeProps>

external interface ReactYouTubeProps : Props {
	var id: String
	var title: String
}
