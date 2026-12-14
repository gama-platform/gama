/***
* Name: Loop Statement
* Author: Benoit Gaudou
* Description: Illustrates the possible uses of the 'loop' statement in GAML. The loop statement has several forms:
*   'loop times: N' repeats a block N times; 'loop var from: a to: b' iterates an integer counter over a range;
*   Bounds are inclusive; without step:, the direction is automatic (+1 or -1).
*   'loop var from: a to: b step: s' respects the sign of the custom step; 'loop var over: container' iterates over a
*   collection; and 'loop while: condition' iterates until a condition becomes false.
*   This model demonstrates each form applied to a list of strings.
* Tags: loop, list, over, times, while, from, to, step, iteration
***/

model LoopsPossibleUses

global {
	list<string> list_of_string <- ["A","list","of","strings","."];
	
	init  {
		// The facet times: is used to repeat a fixed number of times a set of statements:
		loop times: 2 {
			write "======================================";
		} 
		write "= Various uses of the loop statement =";
		loop times: 2 {
			write 	"======================================";
		} 		
		
		// Bounds are inclusive. With no step:, the increment is +1 when from <= to, otherwise -1.
		// Use step: 1 for ascending indices: an empty list then produces no iterations.
		write "----------------------------------";
		write "Loop  from: to: " ;
		write "----------------------------------";

		loop id from: 0 to: length(list_of_string) - 1 step: 1 {
			write "" + id +"th element of " + list_of_string;
			write sample(list_of_string[id]);
		}
		
		// The three facets from:, to: and step: can be used to set the loop step (notice that step can be negative).
		write "----------------------------------";
		write "Loop  from: to: step:" ;
		write "----------------------------------";

		loop id from: 0 to: length(list_of_string) - 1 step: 2 {
			write "" + id +"th element of " + list_of_string;
			write "  " + sample(list_of_string[id]); 
		}

		// An explicit negative step visits indices in reverse, and skips an empty list.
		loop id from: length(list_of_string) - 1 to: 0 step: -1 {
			write "" + id +"th element of " + list_of_string;
			write "  " + sample(list_of_string[id]); 
		}		

		do numeric_loop_conventions();

		// The facet over: can be used to repeat a set of statements while iterating over a full container:
		// Prefer over: when indices are unnecessary: an empty container always produces no iterations.
		write "----------------------------------";
		write "Loop  over: " ;
		write "----------------------------------";

		loop elt over: list_of_string {
			write sample(elt);
		}		
		
		// The facet while: is used to repeat a set of statements while a condition is true.
		// Be careful if the condition is always true, the loop will never end.
		
		write "----------------------------------";
		write "Loop  while: " ;
		write "----------------------------------";

		// For example, while can be used to iterate over a list while a given word is not found.
		string word_to_find <- "of";
		int id <- 0;
		
		loop while: ( (id < length(list_of_string)) and (list_of_string[id] != word_to_find )) {
			write "" + id +"th element of " + list_of_string;
			write "  " + sample(list_of_string[id]); 			
			// id should be incremented ... otherwise the loop while never end.
			id <- id + 1;
		}					
		do break_loop();
	}
	
	action numeric_loop_conventions() {
		write "Numeric loop conventions";
		loop i from: 0 to: -1 {
			write i; // 0, -1: automatic descending direction.
		}
		loop i from: 0 to: -1 step: 1 {
			write i; // Never executed: the explicit step points away from the destination.
		}
		loop i from: 0 to: 2 step: -1 {
			write i; // Never executed either.
		}
		loop i from: 0 to: 5 step: 2 {
			write i; // 0, 2, 4: the destination is not forced into the sequence.
		}
		loop i from: 0.0 to: 1.0 step: 0.25 {
			write i; // 0.0, 0.25, 0.5, 0.75, 1.0.
		}
		// Float steps are subject to rounding; a very small step may not change the counter.
		loop i from: 2 to: 2 step: 0 {
			write i; // Equal bounds execute once, regardless of the step.
		}

		// Bounds and step are evaluated once, even when supplied as variables.
		int increment <- 0;
		int repetitions <- 0;
		loop i from: 0 to: 1 step: increment {
			write i; // 0 three times; changing increment does not change this loop's step.
			increment <- 1;
			repetitions <- repetitions + 1;
			if repetitions = 3 { break; }
		}
		// With unequal bounds, step: 0 repeats indefinitely unless interrupted.
		// Assigning to i would not change the loop's internal counter either.

		list<string> empty_list <- [];
		// Without step: 1, the bounds 0 and -1 would instead visit 0 and -1.
		loop i from: 0 to: length(empty_list) - 1 step: 1 {
			write empty_list[i]; // Never executed.
		}
	}

	// You can interrupt a loop at any time by using the break statement.	
	// The following loop will continue until 
	action break_loop() {
		int i <- 0;
		loop while: true {
			write "" + i + "th iteration!" ;
			if(flip(0.01)) {
				break;
			}
			i <- i + 1;
		}
	}
}

experiment name mode: gui { }
