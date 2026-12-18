/*******************************************************************************************************
 *
 * Utils.java, in gama.extension.traffic, is part of the source code of the GAMA modeling and simulation platform
 * (v.2025-03).
 *
 * (c) 2007-2026 UMI 209 UMMISCO IRD/SU & Partners (IRIT, MIAT, ESPACE-DEV, CTU)
 *
 * Visit https://github.com/gama-platform/gama for license information and contacts.
 *
 ********************************************************************************************************/
package gama.extension.traffic.driving.carfollowing;

import static gama.extension.traffic.driving.DrivingSkill.readyToCross;

import java.util.List;

import org.apache.commons.collections4.OrderedBidiMap;
import org.apache.commons.lang3.tuple.ImmutableTriple;
import org.apache.commons.lang3.tuple.Triple;

import gama.api.kernel.agent.IAgent;
import gama.api.runtime.scope.IScope;
import gama.api.types.geometry.IPoint;
import gama.extension.traffic.driving.DrivingSkill;
import gama.extension.traffic.driving.RoadNodeSkill;
import gama.extension.traffic.driving.RoadSkill;

/**
 * @author minhduc0711
 *
 */
public class Utils {
	/**
	 * Attempts to make lane changing probabilities timestep-agnostic
	 *
	 * @param probaInOneSecond
	 *            a probability with respect to one second
	 * @param timeStep
	 *            the duration of a simulation step
	 * @return the rescaled probability
	 */
	public static double rescaleProba(final double probaInOneSecond, final double timeStep) {
		return Math.min(probaInOneSecond * timeStep, 1.0);
	}

	/**
	 * Compute linked lane limit.
	 *
	 * @param vehicle
	 *            the vehicle
	 * @param road
	 *            the road
	 * @return the int
	 */
	public static int computeLinkedLaneLimit(final IAgent vehicle, final IAgent road) {
		double probaUseLinkedRoad = vehicle.getFloat(vehicle.getScope(), DrivingSkill.PROBA_USE_LINKED_ROAD);
		int linkedLaneLimit = vehicle.getInt(vehicle.getScope(), DrivingSkill.LINKED_LANE_LIMIT);

		IAgent linkedRoad = (IAgent) road.getAttribute(road.getScope(), RoadSkill.LINKED_ROAD);
		int numLinkedLanes = linkedRoad != null ? linkedRoad.getInt(linkedRoad.getScope(), RoadSkill.NUM_LANES) : 0;

		if (probaUseLinkedRoad == 0.0) {
			linkedLaneLimit = 0;
		} else if (linkedLaneLimit == -1) {
			linkedLaneLimit = numLinkedLanes;
		} else {
			linkedLaneLimit = Math.min(linkedLaneLimit, numLinkedLanes);
		}
		return linkedLaneLimit;
	}

	/**
	 * @return an integer indicating the position of point p w.r.t. the vector ab 1 if point p lies on the left side of
	 *         vector ab -1 if point p lies on the right side of vector ab 0 if point p lies on vector ab
	 */
	public static int sideOfPoint(final IPoint a, final IPoint b, final IPoint p) {
		return (int) Math
				.signum((p.getX() - a.getX()) * (b.getY() - a.getY()) - (p.getY() - a.getY()) * (b.getX() - a.getX()));
	}

	/**
	 * Find leader.
	 *
	 * @param scope
	 *            the scope
	 * @param vehicle
	 *            the vehicle
	 * @param lowestLane
	 *            the lowest lane
	 * @return the triple
	 */
	public static Triple<IAgent, Double, Boolean> findLeader(final IScope scope, final IAgent vehicle,
			final int lowestLane) {
		IAgent road = (IAgent) vehicle.getAttribute(scope, DrivingSkill.CURRENT_ROAD);
		IAgent target = (IAgent) vehicle.getAttribute(scope, DrivingSkill.CURRENT_TARGET);
		double distToCurrentTarget = vehicle.getFloat(scope, DrivingSkill.DISTANCE_TO_CURRENT_TARGET);
		double vL = vehicle.getFloat(scope, DrivingSkill.VEHICLE_LENGTH);
		double minSafetyDist = vehicle.getFloat(scope, DrivingSkill.MIN_SAFETY_DISTANCE);
		int numLanesOccupied = vehicle.getInt(scope, DrivingSkill.NUM_LANES_OCCUPIED);

		// The second condition can be false when moving to a new road having more lanes than the previous one.
		if (road != null && lowestLane <= RoadSkill.getNumLanesTotal(road) - numLanesOccupied) {
			Triple<IAgent, Double, Boolean> triple = findNeighborOnCurrentRoad(scope, vehicle, lowestLane, true);
			if (triple != null) return triple;
		}

		// If no leading vehicle is found on the current road, continue to look at the next road
		IAgent leader = null;
		double minGap = Double.MAX_VALUE;
		boolean sameDirection = false;
		IAgent nextRoad = (IAgent) vehicle.getAttribute(scope, DrivingSkill.NEXT_ROAD);
		// If vehicle is approaching an intersection, we need to slow down if
		// 1. The intersection is the final target, the vehicle hasn't decide the next road yet
		// 2. It is not possible to enter the next road (e.g. traffic lights)
		if (nextRoad == null || !readyToCross(scope, vehicle, target, nextRoad))
			// Return a virtual leading vehicle of length 0 to simulate deceleration at intersections
			// NOTE: the added minSafetyDist is necessary for the vehicle to ignore the safety dist when stopping at an
			// endpoint
			return ImmutableTriple.of(target, distToCurrentTarget + minSafetyDist, false);
		boolean willViolateOneway = target == (IAgent) nextRoad.getAttribute(scope, RoadSkill.TARGET_NODE);
		IAgent nextTarget = (IAgent) nextRoad.getAttribute(scope,
				!willViolateOneway ? RoadSkill.TARGET_NODE : RoadSkill.SOURCE_NODE);
		int numLanesNext = nextRoad.getInt(scope, RoadSkill.NUM_LANES);
		int linkedLaneLimit = computeLinkedLaneLimit(vehicle, nextRoad);
		int lowestLaneToCheck = Math.min(lowestLane, numLanesNext + linkedLaneLimit - numLanesOccupied);

		for (int i = 0; i < numLanesOccupied; i += 1) {
			int lane = lowestLaneToCheck + i;
			OrderedBidiMap<Double, IAgent> distMap =
					RoadSkill.getVehicleOrderingMap(scope, nextRoad, lane).inverseBidiMap();
			boolean wrongDirection = (lane < numLanesNext) == false;
			wrongDirection = willViolateOneway ^ wrongDirection;

			if (distMap.isEmpty()) { continue; }

			double tmpLeaderDist = !wrongDirection ? distMap.firstKey() : distMap.lastKey();
			IAgent tmpLeader = distMap.get(tmpLeaderDist);
			if (tmpLeader == null || tmpLeader.dead()) { continue; }
			boolean tmpSameDirection = nextTarget == (IAgent) tmpLeader.getAttribute(scope, DrivingSkill.CURRENT_TARGET);
			double extraGap = !wrongDirection ? RoadSkill.getTotalLength(nextRoad) - tmpLeaderDist : tmpLeaderDist;
			double otherVL = tmpLeader.getFloat(scope, DrivingSkill.VEHICLE_LENGTH);
			double gap = distToCurrentTarget + extraGap - 0.5 * vL - 0.5 * otherVL;

			if (gap < 0) return ImmutableTriple.of(tmpLeader, gap, tmpSameDirection);
			if (gap < minGap) {
				minGap = gap;
				leader = tmpLeader;
				sameDirection = tmpSameDirection;
			}
		}

		if (leader != null) return ImmutableTriple.of(leader, minGap, sameDirection);
		// the road ahead seems to be completely clear
		return ImmutableTriple.of(null, 1e6, false);
	}

	/**
	 * Find follower.
	 *
	 * @param scope
	 *            the scope
	 * @param vehicle
	 *            the vehicle
	 * @param lowestLane
	 *            the lowest lane
	 * @return the triple
	 */
	@SuppressWarnings ("unchecked")
	public static Triple<IAgent, Double, Boolean> findFollower(final IScope scope, final IAgent vehicle,
			final int lowestLane) {
		IAgent road = (IAgent) vehicle.getAttribute(scope, DrivingSkill.CURRENT_ROAD);
		IAgent target = (IAgent) vehicle.getAttribute(scope, DrivingSkill.CURRENT_TARGET);
		double distToCurrentTarget = vehicle.getFloat(scope, DrivingSkill.DISTANCE_TO_CURRENT_TARGET);
		double vL = vehicle.getFloat(scope, DrivingSkill.VEHICLE_LENGTH);
		int numLanesOccupied = vehicle.getInt(scope, DrivingSkill.NUM_LANES_OCCUPIED);

		// The second condition can be false when moving to a bigger road.
		// In case there's new lane with higher index, consider that there's no back vehicle.
		if ((road == null) || (lowestLane > RoadSkill.getNumLanesTotal(road) - numLanesOccupied))
			return ImmutableTriple.of(null, 1e6, false);
		Triple<IAgent, Double, Boolean> triple = findNeighborOnCurrentRoad(scope, vehicle, lowestLane, false);
		if (triple != null) return triple;

		// If there's no follower on the current road, look at all previous roads leading to the current one
		IAgent follower = null;
		double minGap = Double.MAX_VALUE;
		boolean sameDirection = false;
		IAgent sourceNode = target == road.getAttribute(scope, RoadSkill.TARGET_NODE)
				? (IAgent) road.getAttribute(scope, RoadSkill.SOURCE_NODE) : target;
		for (IAgent prevRoad : (List<IAgent>) sourceNode.getAttribute(scope, RoadNodeSkill.ROADS_IN)) {
			int numLanes = prevRoad.getInt(scope, RoadSkill.NUM_LANES);
			int numLanesTotal = RoadSkill.getNumLanesTotal(prevRoad);
			for (int i = 0; i < numLanesOccupied; i += 1) {
				int lane = lowestLane + i;
				if (lane >= numLanesTotal - numLanesOccupied) { break; }

				boolean isLinkedLane = lane >= numLanes;
				if (isLinkedLane) { prevRoad = (IAgent) prevRoad.getAttribute(scope, RoadSkill.LINKED_ROAD); }
				OrderedBidiMap<Double, IAgent> distMap =
						RoadSkill.getVehicleOrderingMap(scope, prevRoad, lane).inverseBidiMap();
				if (distMap.isEmpty()) { continue; }
				double distQuery = !isLinkedLane ? distMap.lastKey() : distMap.firstKey();

				IAgent tmpFollower = distMap.get(distQuery);
				if ((IAgent) tmpFollower.getAttribute(scope, DrivingSkill.CURRENT_TARGET) != sourceNode) {
					// This vehicle is not following the current one, but it's going the other way
					continue;
				}

				boolean tmpSameDirection = sourceNode == (IAgent) tmpFollower.getAttribute(scope, DrivingSkill.CURRENT_TARGET);
				double extraGap = !isLinkedLane ? distQuery : RoadSkill.getTotalLength(prevRoad) - distQuery;
				double gap = RoadSkill.getTotalLength(road) - distToCurrentTarget + extraGap - 0.5 * vL
						- 0.5 * tmpFollower.getFloat(scope, DrivingSkill.VEHICLE_LENGTH);
				if (gap < 0) return ImmutableTriple.of(tmpFollower, gap, tmpSameDirection);
				if (gap < minGap) {
					minGap = gap;
					follower = tmpFollower;
					sameDirection = tmpSameDirection;
				}
			}
		}

		if (follower != null && !follower.dead()) return ImmutableTriple.of(follower, minGap, sameDirection);
		return ImmutableTriple.of(null, 1e6, false);
	}

	/**
	 * Find neighbor on current road.
	 *
	 * @param scope
	 *            the scope
	 * @param vehicle
	 *            the vehicle
	 * @param lowestLane
	 *            the lowest lane
	 * @param isLeader
	 *            the is leader
	 * @return the triple
	 */
	private static Triple<IAgent, Double, Boolean> findNeighborOnCurrentRoad(final IScope scope, final IAgent vehicle,
			final int lowestLane, final boolean isLeader) {
		IAgent road = (IAgent) vehicle.getAttribute(scope, DrivingSkill.CURRENT_ROAD);
		IAgent target = (IAgent) vehicle.getAttribute(scope, DrivingSkill.CURRENT_TARGET);
		double distToCurrentTarget = vehicle.getFloat(scope, DrivingSkill.DISTANCE_TO_CURRENT_TARGET);
		double vL = vehicle.getFloat(scope, DrivingSkill.VEHICLE_LENGTH);
		boolean violatingOneway = vehicle.getBool(scope, DrivingSkill.VIOLATING_ONEWAY);
		int numRoadLanes = road.getInt(scope, RoadSkill.NUM_LANES);
		int numLanesOccupied = vehicle.getInt(scope, DrivingSkill.NUM_LANES_OCCUPIED);

		IAgent neighbor = null;
		double minGap = Double.MAX_VALUE;
		boolean sameDirection = false;
		for (int i = 0; i < numLanesOccupied; i += 1) {
			int lane = lowestLane + i;
			OrderedBidiMap<Double, IAgent> distMap =
					RoadSkill.getVehicleOrderingMap(scope, road, lane).inverseBidiMap();
			boolean wrongDirection = (lane < numRoadLanes) == false;
			wrongDirection = violatingOneway ^ wrongDirection;
			double tmpDistQuery =
					!wrongDirection ? distToCurrentTarget : RoadSkill.getTotalLength(road) - distToCurrentTarget;

			// Another vehicle already occupied the exact same longitudinal spot
			// in this lane, which will lead to a crash if switch
			if (distMap.containsKey(tmpDistQuery) && distMap.get(tmpDistQuery) != vehicle)
				return ImmutableTriple.of(distMap.get(tmpDistQuery), -1.0, false);

			Double k;
			if (isLeader) {
				k = !wrongDirection ? distMap.nextKey(tmpDistQuery) : distMap.previousKey(tmpDistQuery);
			} else {
				k = !wrongDirection ? distMap.previousKey(tmpDistQuery) : distMap.nextKey(tmpDistQuery);
			}
			// No neighbor on this lane
			if (k == null) { continue; }
			double tmpNeighborDist = k;
			IAgent tmpNeighbor = distMap.get(tmpNeighborDist);
			if (tmpNeighbor == null || tmpNeighbor.dead()) { continue; }
			boolean tmpSameDirection = target == (IAgent) tmpNeighbor.getAttribute(scope, DrivingSkill.CURRENT_TARGET);
			double otherVL = tmpNeighbor.getFloat(scope, DrivingSkill.VEHICLE_LENGTH);
			double gap = Math.abs(tmpNeighborDist - tmpDistQuery) - 0.5 * vL - 0.5 * otherVL;

			if (gap < 0)
				// Return immediately if crashing into another vehicle
				return ImmutableTriple.of(tmpNeighbor, gap, tmpSameDirection);
			if (gap < minGap) {
				minGap = gap;
				neighbor = tmpNeighbor;
				sameDirection = tmpSameDirection;
			}
		}

		if (neighbor != null) return ImmutableTriple.of(neighbor, minGap, sameDirection);
		return null;
	}
}
