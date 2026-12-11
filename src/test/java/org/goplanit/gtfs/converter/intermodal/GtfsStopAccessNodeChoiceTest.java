package org.goplanit.gtfs.converter.intermodal;

import org.goplanit.graph.directed.DirectedVerticesImpl;
import org.goplanit.gtfs.converter.intermodal.GtfsStopAccessNodeChoice.LegSegmentOptions;
import org.goplanit.utils.graph.directed.DirectedVertex;
import org.goplanit.utils.id.IdGenerator;
import org.goplanit.utils.misc.Pair;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;

/**
 * Tests choosing the access node of each GTFS stop by the reduced costs of the routes through it, on plain
 * inputs: each leg segment's path length in metres between each pair of its stops' candidate nodes, and the routes'
 * leg segment sequences. Stops are named by letters and candidate nodes numbered, each a vertex of a small graph made
 * when first named, its id, the order it was made in, deciding near-ties
 *
 * @author markr
 */
public class GtfsStopAccessNodeChoiceTest {

  /**
   * The same leg segment sequence a number of times, as that many distinct leg segment sequences passing the same stops
   * would give
   *
   * @param times to repeat it
   * @param legSegmentSequence to repeat
   * @return the leg segment sequences
   */
  private static List<List<LegSegmentOptions>> times(int times, List<LegSegmentOptions> legSegmentSequence) {
    return new ArrayList<>(Collections.nCopies(times, legSegmentSequence));
  }

  /** the vertices of the stops and candidate nodes */
  private final DirectedVerticesImpl vertices =
      new DirectedVerticesImpl(IdGenerator.createIdGroupingToken(GtfsStopAccessNodeChoiceTest.class.getName()));

  /** each stop's vertex by its name */
  private final Map<String, DirectedVertex> stopsByName = new HashMap<>();

  /** each candidate node's vertex by its number */
  private final Map<Integer, DirectedVertex> nodesByNumber = new HashMap<>();

  /**
   * The vertex of a stop, made when first named
   *
   * @param name of the stop
   * @return its vertex
   */
  private DirectedVertex stop(String name) {
    return stopsByName.computeIfAbsent(name, absent -> vertices.getFactory().registerNew());
  }

  /**
   * The vertex of a candidate node, made when first named
   *
   * @param number of the node
   * @return its vertex
   */
  private DirectedVertex node(int number) {
    return nodesByNumber.computeIfAbsent(number, absent -> vertices.getFactory().registerNew());
  }

  /**
   * A leg segment's options
   *
   * @param upstreamStop the leg segment leaves
   * @param downstreamStop the leg segment arrives at
   * @param metres each option's path length: upstream node, downstream node, metres, repeated
   * @return the options
   */
  private LegSegmentOptions legSegment(String upstreamStop, String downstreamStop, double... metres) {
    var metresByAccessNodes = new HashMap<Pair<DirectedVertex, DirectedVertex>, Double>();
    for (int i = 0; i < metres.length; i += 3) {
      metresByAccessNodes.put(Pair.of(node((int) metres[i]), node((int) metres[i + 1])), metres[i + 2]);
    }
    return new LegSegmentOptions(stop(upstreamStop), stop(downstreamStop), metresByAccessNodes);
  }

  /**
   * An island platform S between two one-way tracks, with node 11 on its trains' track and node 12 on the other. The
   * leg on to Q is a little shorter from 12, but the leg in from P is 1.5 km to 11 and 7 km to 12, as the trains
   * would pass the platform, reverse at a switch and come back on the other track. Choosing by the leg on alone would
   * take 12; the route through both legs takes 11
   */
  @Test
  public void islandPlatformTakesItsTrainsTrack() {
    var in = legSegment("P", "S", 1, 11, 1500, 1, 12, 7000);
    var on = legSegment("S", "Q", 11, 21, 1200, 12, 21, 1100);

    var chosen = GtfsStopAccessNodeChoice.chooseAccessNodes(List.of(List.of(in, on)));

    assertEquals(node(11), chosen.get(stop("S")));
    assertEquals(node(1), chosen.get(stop("P")));
    assertEquals(node(21), chosen.get(stop("Q")));
  }

  /**
   * A terminus platform B where trains arrive from M2 in 6 leg segment sequences and turn back to M1 in 8 others. The
   * turnbacks are 90 m shorter from node 32, on a one-way track leaving the platform; the arrivals are 8 km longer to
   * it than to node 31, on the two-way track. Counting the leg segment sequences would take 32; the reduced costs take
   * 31, as they cost the turnbacks 720 m over all against 47.9 km for the arrivals
   */
  @Test
  public void terminusTakesTheNodeTheArrivalsMindMost() {
    var arrival = legSegment("M2", "B", 2, 31, 3851, 2, 32, 11837);
    var turnback = legSegment("B", "M1", 31, 1, 4013, 32, 1, 3923);
    var legSegmentSequences = times(6, List.of(arrival));
    legSegmentSequences.addAll(times(8, List.of(turnback)));

    var chosen = GtfsStopAccessNodeChoice.chooseAccessNodes(legSegmentSequences);

    assertEquals(node(31), chosen.get(stop("B")));
  }

  /**
   * Stop B minds by 8 km which node it takes, from the leg segment sequence A to B; stop C minds by 100 m only, from
   * the leg segment sequence C to D, and prefers node 51. The leg segment sequence B to C connects node 41 to 52 and
   * node 42 to 51 at 1 km, the other pairs at 5 km. B is fixed first, to 41, after which the leg segment sequence B to
   * C makes C take 52; choosing both at once would take 51 and leave B to C at 5 km
   */
  @Test
  public void stopFixedFirstChangesItsNeighboursChoice() {
    var legSegmentSequences = List.of(
        List.of(legSegment("A", "B", 1, 41, 1000, 1, 42, 9000)),
        List.of(legSegment("B", "C", 41, 51, 5000, 41, 52, 1000, 42, 51, 1000, 42, 52, 5000)),
        List.of(legSegment("C", "D", 51, 6, 1000, 52, 6, 1100)));

    var chosen = GtfsStopAccessNodeChoice.chooseAccessNodes(legSegmentSequences);

    assertEquals(node(41), chosen.get(stop("B")));
    assertEquals(node(52), chosen.get(stop("C")));
  }

  /**
   * Stop T's two nodes give the same metres, so it takes the first by node order, the same every run: node 71, made
   * before node 72, so of the lower id, though named second in the options
   */
  @Test
  public void nearTieTakesTheFirstNode() {
    node(71);
    node(72);

    var chosen = GtfsStopAccessNodeChoice.chooseAccessNodes(
        List.of(List.of(legSegment("X", "T", 1, 72, 1000, 1, 71, 1000.4))));

    assertEquals(node(71), chosen.get(stop("T")));
  }

  /**
   * A stop with one candidate node keeps it
   */
  @Test
  public void stopWithOneCandidateKeepsIt() {
    var chosen = GtfsStopAccessNodeChoice.chooseAccessNodes(
        List.of(List.of(legSegment("X", "Y", 1, 8, 1000), legSegment("Y", "Z", 8, 9, 800))));

    assertEquals(Map.of(stop("X"), node(1), stop("Y"), node(8), stop("Z"), node(9)), chosen);
  }
}
