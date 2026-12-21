# Place and route of a synthesized core (synth.tcl or rsd.tcl), out of context on the xc7z020, for the timing after routing.
# Usage, in the directory of synth.dcp: vivado -mode batch -source impl.tcl -tclargs <period in ns> <threads>
lassign $argv period threads
set_param general.maxThreads $threads
open_checkpoint synth.dcp
set clk [get_clocks -quiet clock]
if {$clk eq ""} { error "no clock in synth.dcp" }
set_property HD.CLK_SRC BUFGCTRL_X0Y0 [get_ports -of_objects [get_clocks clock]]
opt_design
place_design
phys_opt_design
route_design
write_checkpoint -force impl.dcp
report_utilization -file impl-util.txt
report_timing_summary -no_detailed_paths -file impl-timing.txt
report_timing -max_paths 20 -nworst 1 -unique_pins -file impl-paths.txt
report_route_status -file impl-route.txt
