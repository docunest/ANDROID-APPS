package btools.router;
import java.util.*;
/** Turn instructions out of BRouter's track: its fields are package-private. {node index, command, roundabout exit}. */
public final class Hints {
  public static List<int[]> of(OsmTrack t) {
    List<int[]> out = new ArrayList<>();
    if (t.voiceHints != null) for (VoiceHint h : t.voiceHints.list) out.add(new int[]{h.indexInTrack, h.cmd, h.roundaboutExit});
    return out;
  }
  /** The OSM tags of the piece of road that ends at this point, or empty. */
  public static String tags(OsmPathElement p) { return p.message == null || p.message.wayKeyValues == null ? "" : p.message.wayKeyValues; }
}
