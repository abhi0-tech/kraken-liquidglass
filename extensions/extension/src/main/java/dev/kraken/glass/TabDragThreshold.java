package dev.kraken.glass;

/** Shared by the native navbar and its interactive settings preview. */
final class TabDragThreshold {
    private TabDragThreshold(){}
    static boolean crossed(float position,float from,float to){
        if(from==to)return false;
        return (position-from)/(to-from)>=0.65f;
    }
}
