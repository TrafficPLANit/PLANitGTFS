package org.goplanit.gtfs.converter.intermodal;

import org.goplanit.gtfs.converter.diagnostics.GtfsEntityIssue;
import org.goplanit.gtfs.parallel.AStarBatchExecutionData;
import org.goplanit.gtfs.parallel.AStarPtLegSegmentBatchExecutorService;
import org.goplanit.gtfs.parallel.LegSegmentPathOptions;
import org.goplanit.utils.network.layer.service.ServiceLegSegment;
import org.goplanit.utils.zoning.TransferZone;
import org.goplanit.utils.zoning.connectoid.TransferConnectoid;

import java.util.List;
import java.util.Set;
import java.util.function.Function;

/**
 * The data {@link AcyclicPtLegSegmentExecutor} works on, filled by {@link AStarPtLegSegmentBatchExecutorService} once
 * its searches are done: the path options of the leg segments whose GTFS stops take their access node from the routes
 * through them, the routes' leg segment sequences of the same modes, and what applying a path needs.
 * <p>
 * Why: the acyclic executor works on what the A* executor found, not on what the A* searches start from, so it has data
 * of its own rather than sharing {@link AStarBatchExecutionData}.
 * </p>
 */
public final class AcyclicPtLegSegmentExecutionData {

  /** the path options, in the order the A* executor submitted their leg segments */
  private final List<LegSegmentPathOptions> pathOptions;

  /** the distinct leg segment sequences of the routes of the same modes */
  private final List<List<ServiceLegSegment>> legSegmentSequences;

  /** profiler tracking what became of each service leg segment */
  private final GtfsIntegrationProfiler profiler;

  /** the transfer connectoids giving access to a transfer zone */
  private final Function<TransferZone, Set<TransferConnectoid>> connectoidsOfAccessZone;

  /** what a GTFS stop was discarded for by the stages preceding the integration, null where it was not */
  private final Function<String, GtfsEntityIssue> discardIssueOf;

  /** the transfer zone each GTFS stop is mapped to now, following a stop attached to another zone */
  private final Function<String, TransferZone> transferZoneOfGtfsStop;

  /**
   * Constructor
   *
   * @param pathOptions in the order the A* executor submitted their leg segments
   * @param legSegmentSequences the distinct leg segment sequences of the routes of the same modes
   * @param profiler tracking what became of each service leg segment
   * @param connectoidsOfAccessZone the transfer connectoids giving access to a transfer zone
   * @param discardIssueOf what a GTFS stop was discarded for by the preceding stages, null where it was not
   * @param transferZoneOfGtfsStop the transfer zone each GTFS stop is mapped to now
   */
  public AcyclicPtLegSegmentExecutionData(
      List<LegSegmentPathOptions> pathOptions,
      List<List<ServiceLegSegment>> legSegmentSequences,
      GtfsIntegrationProfiler profiler,
      Function<TransferZone, Set<TransferConnectoid>> connectoidsOfAccessZone,
      Function<String, GtfsEntityIssue> discardIssueOf,
      Function<String, TransferZone> transferZoneOfGtfsStop) {
    this.pathOptions = pathOptions;
    this.legSegmentSequences = legSegmentSequences;
    this.profiler = profiler;
    this.connectoidsOfAccessZone = connectoidsOfAccessZone;
    this.discardIssueOf = discardIssueOf;
    this.transferZoneOfGtfsStop = transferZoneOfGtfsStop;
  }

  /**
   * The path options, in the order the A* executor submitted their leg segments
   *
   * @return the path options
   */
  public List<LegSegmentPathOptions> getPathOptions() {
    return pathOptions;
  }

  /**
   * The distinct leg segment sequences of the routes of the same modes
   *
   * @return the leg segment sequences
   */
  public List<List<ServiceLegSegment>> getLegSegmentSequences() {
    return legSegmentSequences;
  }

  /**
   * The profiler tracking what became of each service leg segment
   *
   * @return the profiler
   */
  public GtfsIntegrationProfiler getProfiler() {
    return profiler;
  }

  /**
   * The transfer connectoids giving access to a transfer zone
   *
   * @return the function
   */
  public Function<TransferZone, Set<TransferConnectoid>> getConnectoidsOfAccessZone() {
    return connectoidsOfAccessZone;
  }

  /**
   * What a GTFS stop was discarded for by the stages preceding the integration
   *
   * @return the function, giving null where the stop was not discarded
   */
  public Function<String, GtfsEntityIssue> getDiscardIssueOf() {
    return discardIssueOf;
  }

  /**
   * The transfer zone each GTFS stop is mapped to now, following a stop attached to another zone
   *
   * @return the function, giving null for a stop mapped to none
   */
  public Function<String, TransferZone> getTransferZoneOfGtfsStop() {
    return transferZoneOfGtfsStop;
  }
}
