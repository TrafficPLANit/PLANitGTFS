package org.goplanit.gtfs.converter.intermodal;

import org.goplanit.algorithms.shortest.ShortestPathAcyclicMinMaxGeneralised;
import org.goplanit.graph.directed.DirectedEdgesImpl;
import org.goplanit.graph.directed.DirectedVerticesImpl;
import org.goplanit.graph.directed.EdgeSegmentsImpl;
import org.goplanit.graph.directed.acyclic.ACyclicSubGraphImpl;
import org.goplanit.utils.exceptions.PlanItException;
import org.goplanit.utils.exceptions.PlanItRunTimeException;
import org.goplanit.utils.graph.directed.DirectedVertex;
import org.goplanit.utils.graph.directed.EdgeSegment;
import org.goplanit.utils.id.IdGenerator;
import org.goplanit.utils.id.IdGroupingToken;
import org.goplanit.utils.misc.Pair;

import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.SortedSet;
import java.util.TreeMap;
import java.util.TreeSet;

/**
 * Chooses the access node of each GTFS stop from its candidates by the reduced costs of the routes through it.
 * <pre>
 *   var chosen = GtfsStopAccessNodeChoice.chooseAccessNodes(legSegmentSequences);
 *   var accessNode = chosen.get(stop);
 * </pre>
 * Each leg segment sequence of a route, its leg segments each with the path length in metres between each pair of its
 * stops' candidate nodes a path joins, takes the shortest connected path through them. Each candidate of each of its
 * stops then has a reduced cost: the extra metres the sequence runs when its path is forced through the candidate. The
 * stop whose best candidate beats the next, the reduced costs summed over the leg segment sequences, by the most metres
 * is fixed to it first, the leg segment sequences through it worked out again with that node, and so on. Stops whose
 * candidates are within a metre of each other are fixed last, one at a time, each to the first by node order of those
 * within a metre of its best, so a run gives the same result every time. A leg segment sequence is worked out as the
 * connected leg segment sequences it holds, cut where a stop comes again or where no option of a leg segment connects
 * to the path so far. Stops and candidates are vertices, a stop's service node and the physical nodes it may take,
 * ordered by id where order decides.
 * <p>
 * Why: a stop on a platform with tracks on both faces, or a terminus where trains arrive and turn back, has several
 * candidate nodes, and a leg alone cannot tell which its trains use: a node a little better for one leg can make
 * another overshoot to a switch and come back. Summing reduced costs lets the routes that mind most decide, so routes
 * that barely mind do not outvote them, and fixing the most decided stops first lets their neighbours take the node
 * that connects to them. The search is PLANit's acyclic one, as the options of a connected leg segment sequence run
 * from stop to stop in order.
 * </p>
 *
 * @author markr
 */
final class GtfsStopAccessNodeChoice {

  /**
   * A leg segment's two stops and the path length in metres between each pair of their candidate nodes a path joins
   */
  static final class LegSegmentOptions {

    /** the stop the leg segment leaves */
    private final DirectedVertex upstreamStop;

    /** the stop the leg segment arrives at */
    private final DirectedVertex downstreamStop;

    /** the path length in metres by upstream and downstream node */
    private final Map<Pair<DirectedVertex, DirectedVertex>, Double> metresByAccessNodes;

    /**
     * Constructor
     *
     * @param upstreamStop the leg segment leaves
     * @param downstreamStop the leg segment arrives at
     * @param metresByAccessNodes the path length in metres by upstream and downstream node
     */
    LegSegmentOptions(
        DirectedVertex upstreamStop,
        DirectedVertex downstreamStop,
        Map<Pair<DirectedVertex, DirectedVertex>, Double> metresByAccessNodes) {
      this.upstreamStop = upstreamStop;
      this.downstreamStop = downstreamStop;
      this.metresByAccessNodes = metresByAccessNodes;
    }

    /**
     * The stop the leg segment leaves
     *
     * @return the stop
     */
    DirectedVertex getUpstreamStop() {
      return upstreamStop;
    }

    /**
     * The stop the leg segment arrives at
     *
     * @return the stop
     */
    DirectedVertex getDownstreamStop() {
      return downstreamStop;
    }

    /**
     * The path length in metres by upstream and downstream node
     *
     * @return the options
     */
    Map<Pair<DirectedVertex, DirectedVertex>, Double> getMetresByAccessNodes() {
      return metresByAccessNodes;
    }
  }

  /** the reduced cost of a node no path of a leg segment sequence passes through: more than any detour */
  private static final double UNREACHED_REDUCED_COST = 1.0E9;

  /** candidates within this many metres of each other are a near-tie */
  private static final double NEAR_TIE_METRES = 1.0;

  /** the leg segment sequences */
  private final List<List<LegSegmentOptions>> legSegmentSequences;

  /** each stop's candidates still open, in node order, its fixed node only once fixed */
  private final Map<DirectedVertex, SortedSet<DirectedVertex>> openNodes = new TreeMap<>();

  /** the leg segment sequences each stop is on */
  private final Map<DirectedVertex, SortedSet<Integer>> legSegmentSequencesOf = new TreeMap<>();

  /** the reduced costs of each leg segment sequence, per connected leg segment sequence each stop's nodes' */
  private final Map<Integer, List<Pair<DirectedVertex, Map<DirectedVertex, Double>>>> reducedCostsByLegSegmentSequence =
      new HashMap<>();

  /** the reduced costs summed over the leg segment sequences, by stop and node */
  private final Map<DirectedVertex, Map<DirectedVertex, Double>> totalReducedCosts = new TreeMap<>();

  /** the throwaway graph's ids */
  private final IdGroupingToken idToken = IdGenerator.createIdGroupingToken(GtfsStopAccessNodeChoice.class.getName());

  /** the throwaway graph's vertices */
  private final DirectedVerticesImpl vertices = new DirectedVerticesImpl(idToken);

  /** the throwaway graph's edge segments */
  private final EdgeSegmentsImpl edgeSegments = new EdgeSegmentsImpl(idToken);

  /** the throwaway graph's edges */
  private final DirectedEdgesImpl edges = new DirectedEdgesImpl(idToken);

  /** the vertex every connected leg segment sequence starts from */
  private final DirectedVertex start;

  /** the vertex every connected leg segment sequence ends at */
  private final DirectedVertex end;

  /** the vertex of each stop and candidate */
  private final Map<DirectedVertex, Map<DirectedVertex, DirectedVertex>> vertexOf = new HashMap<>();

  /** the edge segment of each leg segment's options */
  private final Map<LegSegmentOptions, Map<Pair<DirectedVertex, DirectedVertex>, EdgeSegment>> edgeSegmentOf =
      new HashMap<>();

  /** the edge segments from the start to each vertex */
  private final Map<DirectedVertex, EdgeSegment> fromStart = new HashMap<>();

  /** the edge segments from each vertex to the end */
  private final Map<DirectedVertex, EdgeSegment> toEnd = new HashMap<>();

  /** the metres of each edge segment, by its id, the start's and end's none */
  private final double[] edgeSegmentMetres;

  /**
   * A vertex of the throwaway graph for a stop and candidate, made on first use
   *
   * @param stop of the vertex
   * @param node of the vertex
   * @return the vertex
   */
  private DirectedVertex vertexFor(DirectedVertex stop, DirectedVertex node) {
    return vertexOf.computeIfAbsent(stop, s -> new HashMap<>()).computeIfAbsent(node, n -> {
      var vertex = vertices.getFactory().registerNew();
      fromStart.put(vertex, registerEdgeSegment(start, vertex));
      toEnd.put(vertex, registerEdgeSegment(vertex, end));
      return vertex;
    });
  }

  /**
   * An edge segment of the throwaway graph from one vertex to another
   *
   * @param from the vertex it leaves
   * @param to the vertex it arrives at
   * @return the edge segment
   */
  private EdgeSegment registerEdgeSegment(DirectedVertex from, DirectedVertex to) {
    try {
      var edge = edges.getFactory().registerNew(from, to, true);
      return edgeSegments.getFactory().registerNew(edge, true, true);
    } catch (PlanItException e) {
      throw new PlanItRunTimeException("Unable to register an option of a stop sequence", e);
    }
  }

  /**
   * The nodes of each stop of a connected leg segment sequence that some connected path through it passes: forward
   * from its first stop's open nodes, then back from its last stop's
   *
   * @param connectedLegSegmentSequence its leg segments, each connecting to the path before it
   * @return per stop of the connected leg segment sequence, in order, its nodes on a connected path
   */
  private List<Set<DirectedVertex>> findNodesOnConnectedPaths(List<LegSegmentOptions> connectedLegSegmentSequence) {
    var reached = new ArrayList<Set<DirectedVertex>>();
    reached.add(new HashSet<>(openNodes.get(connectedLegSegmentSequence.get(0).getUpstreamStop())));
    for (var legSegment : connectedLegSegmentSequence) {
      reached.add(findReachedNodes(legSegment, reached.get(reached.size() - 1)));
    }
    for (int i = connectedLegSegmentSequence.size() - 1; i >= 0; --i) {
      final var options = connectedLegSegmentSequence.get(i).getMetresByAccessNodes().keySet();
      final var onward = reached.get(i + 1);
      reached.get(i).removeIf(node -> options.stream()
          .noneMatch(option -> option.first().equals(node) && onward.contains(option.second())));
    }
    return reached;
  }

  /**
   * The open nodes of a leg segment's downstream stop its options reach from the given nodes of its upstream stop
   *
   * @param legSegment to follow
   * @param from the upstream stop's nodes
   * @return the downstream stop's nodes reached
   */
  private Set<DirectedVertex> findReachedNodes(LegSegmentOptions legSegment, Set<DirectedVertex> from) {
    var open = openNodes.get(legSegment.getDownstreamStop());
    var reached = new HashSet<DirectedVertex>();
    legSegment.getMetresByAccessNodes().keySet().forEach(option -> {
      if (from.contains(option.first()) && open.contains(option.second())) {
        reached.add(option.second());
      }
    });
    return reached;
  }

  /**
   * The connected leg segment sequences a leg segment sequence holds, each worked out on its own: cut where a stop
   * comes again, as the search could cut the loop short, and where no option of a leg segment connects to the path so
   * far. A leg segment none of whose options connects to its upstream stop's open nodes is left out
   *
   * @param legSegmentSequence to cut
   * @return the connected leg segment sequences, each a list of leg segments
   */
  private List<List<LegSegmentOptions>> findConnectedLegSegmentSequences(
      List<LegSegmentOptions> legSegmentSequence) {
    var connectedLegSegmentSequences = new ArrayList<List<LegSegmentOptions>>();
    var connectedLegSegmentSequence = new ArrayList<LegSegmentOptions>();
    var stopsPassed = new HashSet<DirectedVertex>();
    Set<DirectedVertex> reached = null;
    for (var legSegment : legSegmentSequence) {
      if (connectedLegSegmentSequence.isEmpty()) {
        reached = new HashSet<>(openNodes.get(legSegment.getUpstreamStop()));
        stopsPassed.add(legSegment.getUpstreamStop());
      }
      var next = findReachedNodes(legSegment, reached);
      if (next.isEmpty() || stopsPassed.contains(legSegment.getDownstreamStop())) {
        if (!connectedLegSegmentSequence.isEmpty()) {
          connectedLegSegmentSequences.add(connectedLegSegmentSequence);
        }
        connectedLegSegmentSequence = new ArrayList<>();
        stopsPassed.clear();
        reached = new HashSet<>(openNodes.get(legSegment.getUpstreamStop()));
        stopsPassed.add(legSegment.getUpstreamStop());
        next = findReachedNodes(legSegment, reached);
        if (next.isEmpty()) {
          continue;
        }
      }
      connectedLegSegmentSequence.add(legSegment);
      stopsPassed.add(legSegment.getDownstreamStop());
      reached = next;
    }
    if (!connectedLegSegmentSequence.isEmpty()) {
      connectedLegSegmentSequences.add(connectedLegSegmentSequence);
    }
    return connectedLegSegmentSequences;
  }

  /**
   * The reduced cost of each open node of each stop of a connected leg segment sequence: the extra metres its shortest
   * connected path runs when forced through the node, its shortest path from the start plus its shortest path to the
   * end, less the shortest path, found by the acyclic search on two subgraphs of its options on a connected path, one
   * rooted at the start, one at the end
   * <p>
   * Why: the reduced costs say how much a leg segment sequence minds which node a stop takes, none for the node its
   * shortest path passes and more the longer the detour another node forces. For example, a terminus node that makes
   * the trains arriving overshoot to a switch and come back has that detour as its reduced cost. The search walks a
   * subgraph in the order of its root, so the costs from the start need one rooted there and the costs to the end one
   * rooted at the end, the latter inverted; only options on a connected path go in, as the walk needs every vertex
   * connected to its root.
   * </p>
   *
   * @param connectedLegSegmentSequence to work out
   * @return per stop of the connected leg segment sequence, in order, its open nodes' reduced costs
   */
  private List<Pair<DirectedVertex, Map<DirectedVertex, Double>>> findReducedCosts(
      List<LegSegmentOptions> connectedLegSegmentSequence) {
    var onPaths = findNodesOnConnectedPaths(connectedLegSegmentSequence);
    var forward = new ACyclicSubGraphImpl(idToken, start, false, (int) edgeSegments.size());
    var backward = new ACyclicSubGraphImpl(idToken, end, true, (int) edgeSegments.size());
    var stops = new ArrayList<DirectedVertex>();
    stops.add(connectedLegSegmentSequence.get(0).getUpstreamStop());
    connectedLegSegmentSequence.forEach(legSegment -> stops.add(legSegment.getDownstreamStop()));
    List<EdgeSegment> used = new ArrayList<>();
    onPaths.get(0).forEach(node -> used.add(fromStart.get(vertexOf.get(stops.get(0)).get(node))));
    for (int i = 0; i < connectedLegSegmentSequence.size(); ++i) {
      var options = edgeSegmentOf.get(connectedLegSegmentSequence.get(i));
      var upstream = onPaths.get(i);
      var downstream = onPaths.get(i + 1);
      options.forEach((option, edgeSegment) -> {
        if (upstream.contains(option.first()) && downstream.contains(option.second())) {
          used.add(edgeSegment);
        }
      });
    }
    var lastStop = stops.get(stops.size() - 1);
    onPaths.get(onPaths.size() - 1).forEach(node -> used.add(toEnd.get(vertexOf.get(lastStop).get(node))));
    used.forEach(edgeSegment -> {
      forward.addEdgeSegment(edgeSegment);
      backward.addEdgeSegment(edgeSegment);
    });

    var fromStartMetres = new ShortestPathAcyclicMinMaxGeneralised(
        forward, true, edgeSegmentMetres, (int) vertices.size()).executeOneToAll(start);
    var toEndMetres = new ShortestPathAcyclicMinMaxGeneralised(
        backward, true, edgeSegmentMetres, (int) vertices.size()).executeAllToOne(end);
    double shortest = fromStartMetres.getMinCostToReach(end);

    var reducedCosts = new ArrayList<Pair<DirectedVertex, Map<DirectedVertex, Double>>>();
    for (int i = 0; i < stops.size(); ++i) {
      var stop = stops.get(i);
      var metres = new HashMap<DirectedVertex, Double>();
      for (var node : openNodes.get(stop)) {
        metres.put(node, onPaths.get(i).contains(node) ? fromStartMetres.getMinCostToReach(vertexOf.get(stop).get(node))
            + toEndMetres.getMinCostToReach(vertexOf.get(stop).get(node)) - shortest : UNREACHED_REDUCED_COST);
      }
      reducedCosts.add(Pair.of(stop, metres));
    }
    return reducedCosts;
  }

  /**
   * Add a leg segment sequence's reduced costs to the totals, or take them off
   *
   * @param legSegmentSequenceIndex of the leg segment sequence
   * @param sign 1 to add, -1 to take off
   */
  private void addReducedCosts(int legSegmentSequenceIndex, double sign) {
    reducedCostsByLegSegmentSequence.get(legSegmentSequenceIndex).forEach(stopReducedCosts ->
        stopReducedCosts.second().forEach((node, metres) ->
            totalReducedCosts.get(stopReducedCosts.first()).merge(node, sign * metres, Double::sum)));
  }

  /**
   * Work out a leg segment sequence's reduced costs again, with the nodes open now, and add them to the totals
   *
   * @param legSegmentSequenceIndex of the leg segment sequence
   */
  private void updateReducedCosts(int legSegmentSequenceIndex) {
    var reducedCosts = new ArrayList<Pair<DirectedVertex, Map<DirectedVertex, Double>>>();
    findConnectedLegSegmentSequences(legSegmentSequences.get(legSegmentSequenceIndex)).forEach(
        connectedLegSegmentSequence -> reducedCosts.addAll(findReducedCosts(connectedLegSegmentSequence)));
    reducedCostsByLegSegmentSequence.put(legSegmentSequenceIndex, reducedCosts);
    addReducedCosts(legSegmentSequenceIndex, 1.0);
  }

  /**
   * The stop to fix next and its node: the open stop whose best node's total reduced cost beats the next by the most
   * metres, else, when all are near-ties, the first open stop, to the first node by node order within a metre of its
   * best
   * <p>
   * Why: a stop decided by kilometres is surely right, so fixing it first lets the leg segment sequences through it
   * show its neighbours which of their nodes connects to it; a stop whose nodes are within a metre of each other does
   * not mind, so it waits until its neighbours are fixed, and node order then keeps the result the same every run.
   * </p>
   *
   * @return the stop and node, null when no stop is open
   */
  private Pair<DirectedVertex, DirectedVertex> chooseNextStop() {
    Pair<DirectedVertex, DirectedVertex> chosen = null;
    double chosenGap = -1;
    for (var entry : openNodes.entrySet()) {
      if (entry.getValue().size() < 2) {
        continue;
      }
      var stopReducedCosts = totalReducedCosts.get(entry.getKey());
      DirectedVertex best = null;
      double bestMetres = Double.POSITIVE_INFINITY;
      double secondMetres = Double.POSITIVE_INFINITY;
      for (var node : entry.getValue()) {
        double metres = stopReducedCosts.getOrDefault(node, 0.0);
        if (metres < bestMetres) {
          secondMetres = bestMetres;
          bestMetres = metres;
          best = node;
        } else if (metres < secondMetres) {
          secondMetres = metres;
        }
      }
      double gap = secondMetres - bestMetres;
      if (gap <= NEAR_TIE_METRES) {
        final double nearTieMetres = bestMetres + NEAR_TIE_METRES;
        best = entry.getValue().stream()
            .filter(node -> stopReducedCosts.getOrDefault(node, 0.0) <= nearTieMetres).findFirst().orElse(best);
        gap = 0;
      }
      if (gap > chosenGap) {
        chosen = Pair.of(entry.getKey(), best);
        chosenGap = gap;
      }
    }
    return chosen;
  }

  /**
   * Constructor, building the throwaway graph of the leg segment sequences' options and each stop's candidates
   * <p>
   * Why: the graph is built once, with a vertex per stop and candidate, an edge segment per option, and edge segments
   * from a start vertex to every vertex and from every vertex to an end vertex, so that each connected leg segment
   * sequence is only a subgraph of it, however often the leg segment sequences are worked out again as stops are fixed.
   * </p>
   *
   * @param legSegmentSequences the routes' leg segment sequences
   */
  private GtfsStopAccessNodeChoice(Collection<? extends List<LegSegmentOptions>> legSegmentSequences) {
    this.legSegmentSequences = new ArrayList<>(legSegmentSequences);
    this.start = vertices.getFactory().registerNew();
    this.end = vertices.getFactory().registerNew();
    var metres = new HashMap<EdgeSegment, Double>();
    for (int index = 0; index < this.legSegmentSequences.size(); ++index) {
      for (var legSegment : this.legSegmentSequences.get(index)) {
        for (var stop : List.of(legSegment.getUpstreamStop(), legSegment.getDownstreamStop())) {
          legSegmentSequencesOf.computeIfAbsent(stop, s -> new TreeSet<>()).add(index);
          openNodes.computeIfAbsent(stop, s -> new TreeSet<>());
          totalReducedCosts.computeIfAbsent(stop, s -> new HashMap<>());
        }
        if (edgeSegmentOf.containsKey(legSegment)) {
          continue;
        }
        var options = new HashMap<Pair<DirectedVertex, DirectedVertex>, EdgeSegment>();
        legSegment.getMetresByAccessNodes().forEach((option, optionMetres) -> {
          openNodes.get(legSegment.getUpstreamStop()).add(option.first());
          openNodes.get(legSegment.getDownstreamStop()).add(option.second());
          var edgeSegment = registerEdgeSegment(vertexFor(legSegment.getUpstreamStop(), option.first()),
              vertexFor(legSegment.getDownstreamStop(), option.second()));
          options.put(option, edgeSegment);
          metres.put(edgeSegment, optionMetres);
        });
        edgeSegmentOf.put(legSegment, options);
      }
    }
    this.edgeSegmentMetres = new double[(int) edgeSegments.size()];
    metres.forEach((edgeSegment, optionMetres) -> edgeSegmentMetres[(int) edgeSegment.getId()] = optionMetres);
  }

  /**
   * Fix every stop's node: work out each leg segment sequence's reduced costs, then fix the stop chosen next, see
   * {@link #chooseNextStop()}, work out the leg segment sequences through it again, and so on
   * <p>
   * Why one stop at a time: fixing every stop at once by its reduced costs could give neighbouring stops nodes no path
   * joins. For example, a route from stop X to stop Y with options X1 to Y1 and X2 to Y2 only, another route pulling X
   * to X1 and a third pulling Y to Y2: fixed together, X takes X1 and Y takes Y2, and the first route's leg segment has
   * no path. Fixed one at a time, once X takes X1 the first route is worked out again, Y2 no longer reachable for it,
   * so Y takes Y1 unless the third route minds more than a lost leg segment.
   * </p>
   *
   * @return each stop's node
   */
  private Map<DirectedVertex, DirectedVertex> choose() {
    for (int index = 0; index < legSegmentSequences.size(); ++index) {
      updateReducedCosts(index);
    }
    for (var next = chooseNextStop(); next != null; next = chooseNextStop()) {
      var stop = next.first();
      legSegmentSequencesOf.get(stop).forEach(index -> addReducedCosts(index, -1.0));
      openNodes.put(stop, new TreeSet<>(List.of(next.second())));
      legSegmentSequencesOf.get(stop).forEach(this::updateReducedCosts);
    }
    var chosen = new HashMap<DirectedVertex, DirectedVertex>();
    openNodes.forEach((stop, nodes) -> {
      if (!nodes.isEmpty()) {
        chosen.put(stop, nodes.first());
      }
    });
    return chosen;
  }

  /**
   * Choose the access node of each stop of the given leg segment sequences, see the class description
   *
   * @param legSegmentSequences the routes' leg segment sequences, each a list of leg segments with their options, the
   *                            same leg segment the same instance in every leg segment sequence passing it
   * @return each stop's access node, for every stop with a candidate
   */
  static Map<DirectedVertex, DirectedVertex> chooseAccessNodes(
      Collection<? extends List<LegSegmentOptions>> legSegmentSequences) {
    return new GtfsStopAccessNodeChoice(legSegmentSequences).choose();
  }
}
