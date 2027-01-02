/**
* Name: Chart legend regression
* Description: Manual regression coverage for hidden, sparse and vertically oriented histogram labels.
* Tags: test, chart, legend
*/

model chart_legend_regression

experiment "Chart legend regression" mode: gui {
	init {
		gama.pref_cast_container_contents <- true;
	}
	output {
		layout consoles: false parameters: false;
		display "Legend cases" {
			chart "Initial data enabled by default" kind: histogram {
				datalist [1, 2, 3, 4] legend: "initial values";
			}
		}
		display "Legend cases2" {
			chart "Initial data disabled" kind: histogram include_init: false {
				datalist [1, 2, 3, 4] legend: "after first cycle";
			}
		}
		display "Legend cases3" {
			chart "No legend" kind: histogram {
				datalist [1, 2, 3, 4] legend: false;
			}
		}
		display "Legend cases4" {
			chart "Nil legend" kind: histogram {
				datalist [1, 2, 3, 4] legend: nil;
			}
		}
		display "Legend cases5" {
			chart "Sparse labels" kind: histogram {
				datalist range(0, 256)
					legend: range(0, 256) collect (each mod 15 = 0 ? string(each) : nil);
			}
		}
		display "Legend cases6" {
			chart "Vertical legend" kind: histogram legend_orientation: vertical {
				datalist [1, 2, 3, 4] legend: ["first", "second", "third", "fourth"];
			}
		}
	}
}
