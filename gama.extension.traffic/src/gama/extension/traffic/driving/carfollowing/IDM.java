/*******************************************************************************************************
 *
 * IDM.java, in gaml.extensions.traffic, is part of the source code of the
 * GAMA modeling and simulation platform .
 *
 * (c) 2007-2024 UMI 209 UMMISCO IRD/SU & Partners (IRIT, MIAT, TLU, CTU)
 *
 * Visit https://github.com/gama-platform/gama for license information and contacts.
 * 
 ********************************************************************************************************/
package gama.extension.traffic.driving.carfollowing;

import gama.annotations.constants.IKeyword;
import gama.api.kernel.agent.IAgent;
import gama.api.runtime.scope.IScope;
import gama.extension.traffic.driving.DrivingSkill;
import gama.extension.traffic.driving.RoadSkill;

/**
 * The Class IDM.
 */
public class IDM {
	/**
	 * Computes the acceleration according to the Intelligent Driver Model
	 * (https://traffic-simulation.de/info/info_IDM.html), see also the driving skill's `violating_oneway` attribute
	 *
	 * @param scope
	 * @param vehicle      the vehicle whose acceleration will be computed
	 * @param leadingDist  the bumper-to-bumper gap with its leading vehicle
	 * @param leadingSpeed the speed of the leading vehicle
	 * @return the resulting acceleration (deceleration if it is < 0)
	 */
	public static double computeAcceleration(final IScope scope,
			final IAgent vehicle,
			final IAgent road,
			final double leadingDist,
			final double leadingSpeed) {
		// IDM params
		double T = vehicle.getFloat(scope, DrivingSkill.TIME_HEADWAY);
		double a = vehicle.getFloat(scope, DrivingSkill.MAX_ACCELERATION);
		double b = vehicle.getFloat(scope, DrivingSkill.MAX_DECELERATION);
		double v0 = Math.min(vehicle.getFloat(scope, DrivingSkill.MAX_SPEED),
				vehicle.getFloat(scope, DrivingSkill.SPEED_COEFF) * road.getFloat(scope, RoadSkill.MAXSPEED));
		double s0 = vehicle.getFloat(scope, DrivingSkill.MIN_SAFETY_DISTANCE);
		double delta = vehicle.getFloat(scope, DrivingSkill.DELTA_IDM);

		double s = leadingDist;
		double v = vehicle.getFloat(scope, IKeyword.SPEED);
		double dv = v - leadingSpeed;

		double sStar = s0 + Math.max(0, v * T + v * dv / 2 / Math.sqrt(a * b));
		double accel = a * (1 - Math.pow(v / v0, delta) - Math.pow(sStar / s, 2));

		return accel;
	}
}
