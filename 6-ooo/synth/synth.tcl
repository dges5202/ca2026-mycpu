# Synthesis of the core for xc7z020 (D-006). Usage: vivado -mode batch -source synth.tcl -tclargs <sv directory> <period in ns> <threads> [impl]
# With "impl", the main memory is memory_impl.sv in place of a black box, for place and route (impl.tcl).
set here [file dirname [file normalize [info script]]]
lassign $argv sv period threads mode
set_param general.maxThreads $threads
foreach f [glob $sv/*.sv] { if {![regexp {/(MainMemory|arr_\w+)\.sv$} $f]} { read_verilog -sv $f } }
read_verilog -sv [list $here/top.sv [expr {$mode eq "impl" ? "$here/memory_impl.sv" : "$here/memory_stub.sv"}]]
synth_design -top synth_top -part xc7z020clg484-1 -mode out_of_context -flatten_hierarchy rebuilt
create_clock -name clock -period $period [get_ports clock]
write_checkpoint -force synth.dcp
report_utilization -file util.txt
report_utilization -hierarchical -hierarchical_depth 4 -file util-hier.txt
report_timing_summary -no_detailed_paths -file timing.txt
report_timing -max_paths 20 -nworst 1 -unique_pins -file paths.txt
