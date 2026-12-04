# Auto-zoom q3.fst onto the chosen division: 34÷1 at pc=80000da4
# Usage:
#   gtkwave build/q1/q3.fst notes/gtkwave/q3-div34.tcl

set nfacs [ gtkwave::getNumFacs ]
puts "facs=$nfacs"

set names {
  TOP.SimTop.io_obs_core_pc
  TOP.SimTop.cpu.completes
  TOP.SimTop.cpu.regs_io_wen
  TOP.SimTop.cpu.execute.io_done
  TOP.SimTop.io_obs_div_reqValid
  TOP.SimTop.io_obs_div_reqReady
  TOP.SimTop.io_obs_div_busy
  TOP.SimTop.io_obs_div_respValid
  TOP.SimTop.io_obs_div_result
  TOP.SimTop.io_obs_div_dividend
  TOP.SimTop.io_obs_div_divisor
  TOP.SimTop.cpu.execute.divider.x
  TOP.SimTop.cpu.execute.divider.y
  TOP.SimTop.cpu.execute.divider.remainder
  TOP.SimTop.cpu.execute.divider.count
  TOP.SimTop.cpu.execute.divider.state
}

set added {}
foreach name $names {
  if {[catch {gtkwave::addSignalsFromList $name} err]} {
    puts "skip $name ($err)"
  } else {
    lappend added $name
  }
}
puts "added: $added"

# Second div window (ps): fire~25483, resp~25551
gtkwave::setZoomRangeTimes 25480 25560
puts "zoomed 25480..25560 (34/1 @ pc 80000da4)"
