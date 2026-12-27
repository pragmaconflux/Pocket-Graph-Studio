package com.abrah.nightmare

/** The count beside Queue: images still waiting, out of every image in this batch of work. */
internal object QueueCount {
    /** [started] includes the image being made now. Nothing is shown for a single image. */
    fun label(started:Int,waiting:Int)=if(started+waiting>1)"Queue · $waiting/${started+waiting}" else "Queue"
    fun spoken(started:Int,waiting:Int)=if(started+waiting>1)"Queue, $waiting of ${started+waiting} still waiting" else "Queue"
}
