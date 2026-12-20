/*******************************************************************************************************
 *
 * MOBIL.java, in gaml.extensions.traffic, is part of the source code of the GAMA modeling and simulation
 * platform .
 *
 * (c) 2007-2024 UMI 209 UMMISCO IRD/SU & Partners (IRIT, MIAT, TLU, CTU)
 *
 * Visit https://github.com/gama-platform/gama for license information and contacts.
 *
 ********************************************************************************************************/
package gama.extension.traffic.driving.carfollowing;

import static gama.extension.traffic.driving.carfollowing.Utils.findFollower;
import static gama.extension.traffic.driving.carfollowing.Utils.findLeader;
import static gama.extension.traffic.driving.carfollowing.Utils.rescaleProba;

import java.util.List;
import java.util.stream.IntStream;

import org.apache.commons.lang3.tuple.ImmutablePair;
import org.apache.commons.lang3.tuple.Triple;

import gama.api.exceptions.GamaRuntimeException;
import gama.annotations.constants.IKeyword;
import gama.api.kernel.agent.IAgent;
import gama.api.runtime.scope.IScope;
import gama.extension.traffic.driving.DrivingSkill;
import gama.extension.traffic.driving.RoadSkill;

/**
 * The Class MOBIL.
 */
public class MOBIL {
	/**
	 * Choose a new lane according to the lane change model MOBIL (https://traffic-simulation.de/info/info_MOBIL.html).
	 *
	 * @param scope
	 * @param road
	 *            the road which the vehicle is moving on
	 * @param segment
	 *            the index of the current road segment
	 * @param distToSegmentEnd
	 *            the distance to the endpoint of the segment
	 * @return a pair composed of the optimal lowest lane index and the resulting acceleration of the vehicle
	 */
	@SuppressWarnings ("unchecked")
	public static ImmutablePair<Integer, Double> chooseLane(final IScope scope, final IAgent vehicle, final IAgent road,
			final int currentLowestLane) {
		double VL = vehicle.getFloat(scope, DrivingSkill.VEHICLE_LENGTH);
		int numLanesOccupied = vehicle.getInt(scope, DrivingSkill.NUM_LANES_OCCUPIED);

		// Rescale probabilities based on step duration
		double timeStep = scope.getSimulation().getClock().getStepInSeconds();
		Double probaUseLinkedRoad = rescaleProba(vehicle.getFloat(scope, DrivingSkill.PROBA_USE_LINKED_ROAD), timeStep);

		int numCurrentLanes = road.getInt(scope, RoadSkill.NUM_LANES);
		int linkedLaneLimit = Utils.computeLinkedLaneLimit(vehicle, road);
		List<Integer> allowedLanes = (List<Integer>) vehicle.getAttribute(scope, DrivingSkill.ALLOWED_LANES);

		int numValidRoadLanes = numCurrentLanes + linkedLaneLimit;
		if (numLanesOccupied > numValidRoadLanes) {
			String msg = String.format(
					"%s occupies %d lanes, and it is unable to enter %s where there are only %d lane(s) available",
					vehicle.getName(), numLanesOccupied, road.getName(), numValidRoadLanes);
			throw GamaRuntimeException.error(msg, scope);
		}

		// Determine the lanes which is considered for switching
		int laneChangeLimit = vehicle.getInt(scope, DrivingSkill.LANE_CHANGE_LIMIT);
		int lower = 0;
		int upper = numCurrentLanes + linkedLaneLimit - numLanesOccupied;
		if (laneChangeLimit != -1) {
			lower = Math.max(lower, currentLowestLane - laneChangeLimit);
			upper = Math.min(upper, currentLowestLane + laneChangeLimit);
		}
		List<Integer> limitedLaneRange = IntStream.rangeClosed(lower, upper).boxed().toList();

		// Compute acceleration if the vehicle stays on the same lane
		Triple<IAgent, Double, Boolean> leaderTriple = findLeader(scope, vehicle, currentLowestLane);
		Triple<IAgent, Double, Boolean> followerTriple = findFollower(scope, vehicle, currentLowestLane);
		IAgent currentBackVehicle = followerTriple != null ? followerTriple.getLeft() : null;
		double stayAccelM;
		if (leaderTriple.getMiddle() < 0) { // || followerTriple == null) {
			stayAccelM = -Double.MAX_VALUE;
		} else {
			// Find the leading vehicle on current lanes
			IAgent leadingVehicle = leaderTriple.getLeft();
			double leadingDist = leaderTriple.getMiddle();
			boolean leadingSameDirection = leaderTriple.getRight();
			// findLeader returns a null left agent when the road ahead is completely clear or when the vehicle is
			// stopped at an intersection: keep the original null-safe speed read (0.0) of the removed forwarding hook
			double leadingSpeed = leadingVehicle != null && leadingVehicle.hasAttribute(scope, IKeyword.SPEED)
					? leadingVehicle.getFloat(scope, IKeyword.SPEED) : 0.0;
			leadingSpeed = leadingSameDirection ? leadingSpeed : -leadingSpeed;
			vehicle.setAttribute(scope, DrivingSkill.LEADING_VEHICLE, leadingVehicle);
			vehicle.setFloat(scope, DrivingSkill.LEADING_DISTANCE, leadingDist);
			vehicle.setFloat(scope, DrivingSkill.LEADING_SPEED, leadingSpeed);
			vehicle.setAttribute(scope, DrivingSkill.FOLLOWER, currentBackVehicle);
			// Calculate acc(M) - Acceleration of current vehicle M if no lane change occurs
			stayAccelM = IDM.computeAcceleration(scope, vehicle, road, leadingDist, leadingSpeed);
			// Do not allow changing lane when approaching intersections
			// Reason: in some cases the vehicle is forced to slow down (e.g. approaching final target in path),
			// but it can gain acceleration by switching lanes to follow another moving vehicle.
			if (leadingVehicle != null && leadingVehicle.getSpecies().implementsSkill("intersection")
					|| vehicle.getFloat(scope, DrivingSkill.TIME_SINCE_LC) < vehicle.getFloat(scope, DrivingSkill.LC_COOLDOWN)) {
				double t = vehicle.getFloat(scope, DrivingSkill.TIME_SINCE_LC);
				vehicle.setFloat(scope, DrivingSkill.TIME_SINCE_LC, t + timeStep);
				return ImmutablePair.of(currentLowestLane, stayAccelM);
			}
		}
		int bestLowestLane = currentLowestLane;
		double bestAccel = stayAccelM;
		double bestIncentive = 0;

		// Examine all lanes within range
		for (int tmpLowestLane : limitedLaneRange) {
			if (tmpLowestLane == currentLowestLane
					|| !allowedLanes.isEmpty() && !allowedLanes.contains(tmpLowestLane)) {
				continue;
			}

			if ((currentLowestLane <= numCurrentLanes - numLanesOccupied
					&& tmpLowestLane > numCurrentLanes - numLanesOccupied)
					&& (scope.getRandom().next() > probaUseLinkedRoad)) {
				continue;
			}

			Triple<IAgent, Double, Boolean> newLeaderTriple = findLeader(scope, vehicle, tmpLowestLane);
			Triple<IAgent, Double, Boolean> newFollowerTriple = findFollower(scope, vehicle, tmpLowestLane);

			if (newLeaderTriple.getMiddle() < 0 || newFollowerTriple.getMiddle() < 0) {
				// Will crash into another vehicle if switch to this lane
				continue;
			}

			// Find the leading vehicle of M on this new lane
			IAgent leadingVehicle = newLeaderTriple.getLeft();
			double leadingDist = newLeaderTriple.getMiddle();
			boolean leadingSameDirection = newLeaderTriple.getRight();
			// null-safe as above: the candidate lane may have a completely clear road ahead
			double leadingSpeed = leadingVehicle != null && leadingVehicle.hasAttribute(scope, IKeyword.SPEED)
					? leadingVehicle.getFloat(scope, IKeyword.SPEED) : 0.0;
			leadingSpeed = leadingSameDirection ? leadingSpeed : -leadingSpeed;

			// Calculate acc'(M) - acceleration of M on new lane
			double changeAccelM = IDM.computeAcceleration(scope, vehicle, road, leadingDist, leadingSpeed);

			// Find back vehicle B' on new lane
			double stayAccelB;
			double changeAccelB;
			// Ignore follower in incentive criterion if:
			// 1. No follower was found
			// 2. New follower if switch lanes is still the old one
			// 3. The follower is actually following another vehicle
			if (newFollowerTriple.getLeft() == null || newFollowerTriple.getLeft() == currentBackVehicle
					|| newFollowerTriple.getLeft().getFloat(scope, DrivingSkill.LEADING_DISTANCE) < newFollowerTriple.getMiddle()) {
				stayAccelB = 0;
				changeAccelB = 0;
			} else {
				IAgent backVehicle = newFollowerTriple.getLeft();
				double backDist = newFollowerTriple.getMiddle();
				// Calculate acc(B') - acceleration of B' if M does not change to this lane
				// NOTE: in this case, the leading vehicle is the one we have found above for M
				stayAccelB =
						IDM.computeAcceleration(scope, backVehicle, road, backDist + VL + leadingDist, leadingSpeed);
				// Calculate acc'(B') - acceleration of B' if M changes to this lane
				// NOTE: in this case, M is the new leading vehicle of B'
				changeAccelB = IDM.computeAcceleration(scope, backVehicle, road, backDist, vehicle.getFloat(scope, IKeyword.SPEED));
			}

			// MOBIL params
			double p = vehicle.getFloat(scope, DrivingSkill.POLITENESS_FACTOR);
			double bSave = vehicle.getFloat(scope, DrivingSkill.MAX_SAFE_DECELERATION);
			double aThr = vehicle.getFloat(scope, DrivingSkill.ACC_GAIN_THRESHOLD);
			double aBias = vehicle.getFloat(scope, DrivingSkill.ACC_BIAS);

			// Safety criterion
			if (changeAccelB <= -bSave) { continue; }

			// Incentive criterion
			boolean biasCond = vehicle.getBool(scope, DrivingSkill.RIGHT_SIDE_DRIVING) ? tmpLowestLane < currentLowestLane
					: tmpLowestLane > currentLowestLane;
			int biasSign = biasCond ? 1 : -1;
			double incentive = changeAccelM - stayAccelM + p * (changeAccelB - stayAccelB) + aBias * biasSign;
			if (incentive > aThr && incentive > bestIncentive) {
				bestIncentive = incentive;
				bestLowestLane = tmpLowestLane;
				bestAccel = changeAccelM;
				vehicle.setAttribute(scope, DrivingSkill.LEADING_VEHICLE, leadingVehicle);
				vehicle.setFloat(scope, DrivingSkill.LEADING_DISTANCE, leadingDist);
				vehicle.setFloat(scope, DrivingSkill.LEADING_SPEED, leadingSpeed);
				vehicle.setAttribute(scope, DrivingSkill.FOLLOWER, newFollowerTriple.getLeft());
			}
		}

		if (bestLowestLane != currentLowestLane) {
			vehicle.setFloat(scope, DrivingSkill.TIME_SINCE_LC, 0.0);
		} else {
			double t = vehicle.getFloat(scope, DrivingSkill.TIME_SINCE_LC);
			vehicle.setFloat(scope, DrivingSkill.TIME_SINCE_LC, t + timeStep);
		}
		return ImmutablePair.of(bestLowestLane, bestAccel);
	}
}
