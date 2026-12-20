# The same synthesis as synth.tcl for RSD's core: no debug registers, no performance counters, memory outside.
# Usage: vivado -mode batch -source rsd.tcl -tclargs <rsd/Processor directory> <period in ns> <threads>
lassign $argv rsd period threads
set_param general.maxThreads $threads
set mk [open $rsd/Src/Makefiles/CoreSources.inc.mk]; set text [read $mk]; close $mk
set files {}
foreach var {TYPES CORE_MODULES} {
  regexp "\n$var = \\\\\n(.*?)\n\n" $text -> body
  foreach f [regexp -all -inline {\S+\.sv} $body] { if {[lsearch $files $rsd/Src/$f] < 0} { lappend files $rsd/Src/$f } }
}
read_verilog -sv $files
synth_design -top Core -part xc7z020clg484-1 -mode out_of_context -flatten_hierarchy rebuilt -include_dirs $rsd/Src \
  -verilog_define RSD_SYNTHESIS -verilog_define RSD_SYNTHESIS_VIVADO -verilog_define RSD_DISABLE_DEBUG_REGISTER \
  -verilog_define RSD_DISABLE_PERFORMANCE_COUNTER -verilog_define REF=input
create_clock -name clock -period $period [get_ports clk]
write_checkpoint -force synth.dcp
report_utilization -file util.txt
report_utilization -hierarchical -hierarchical_depth 4 -file util-hier.txt
report_timing_summary -no_detailed_paths -file timing.txt
report_timing -max_paths 20 -nworst 1 -unique_pins -file paths.txt
