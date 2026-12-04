# Regenerate notes/gtkwave/q3-div34.gtkw with signals + zoom already set.
set out "/home/dges5202/Computer_architecture/homework/ca2026-mycpu/notes/gtkwave/q3-div34.gtkw"

foreach name {
  TOP.SimTop.io_obs_core_pc[31:0]
  TOP.SimTop.cpu.completes
  TOP.SimTop.cpu.regs_io_wen
  TOP.SimTop.cpu.execute.io_done
  TOP.SimTop.io_obs_div_reqValid
  TOP.SimTop.io_obs_div_reqReady
  TOP.SimTop.io_obs_div_busy
  TOP.SimTop.io_obs_div_respValid
  TOP.SimTop.io_obs_div_result[31:0]
  TOP.SimTop.io_obs_div_dividend[31:0]
  TOP.SimTop.io_obs_div_divisor[31:0]
  TOP.SimTop.cpu.execute.divider.x[31:0]
  TOP.SimTop.cpu.execute.divider.y[31:0]
  TOP.SimTop.cpu.execute.divider.remainder[31:0]
  TOP.SimTop.cpu.execute.divider.count[4:0]
  TOP.SimTop.cpu.execute.divider.state[1:0]
} {
  gtkwave::addSignalsFromList $name
}

# Hex for multi-bit traces
gtkwave::highlightSignalsFromList [list \
  TOP.SimTop.io_obs_core_pc[31:0] \
  TOP.SimTop.io_obs_div_result[31:0] \
  TOP.SimTop.io_obs_div_dividend[31:0] \
  TOP.SimTop.io_obs_div_divisor[31:0] \
  TOP.SimTop.cpu.execute.divider.x[31:0] \
  TOP.SimTop.cpu.execute.divider.y[31:0] \
  TOP.SimTop.cpu.execute.divider.remainder[31:0] \
  TOP.SimTop.cpu.execute.divider.count[4:0] \
  TOP.SimTop.cpu.execute.divider.state[1:0] \
]
gtkwave::/Edit/Data_Format/Hex
gtkwave::/Edit/UnHighlight_All

# Markers: fire / resp of 34÷1
gtkwave::setMarker 25483
gtkwave::setNamedMarker A 25483 "fire"
gtkwave::setNamedMarker B 25551 "resp"

gtkwave::setZoomRangeTimes 25480 25560
puts "window [gtkwave::getWindowStartTime] .. [gtkwave::getWindowEndTime]"

# Write_Save_File uses current save name; set via argv trick — use Write_Save_File_As if needed
# Menu command writes to [savefile]; force by copying path into wish
catch {gtkwave::/File/Write_Save_File}
# Fallback: many builds only persist via As + env; dump displayed list for debug
puts "signals: [gtkwave::getDisplayedSignals]"
puts "DONE — if $out missing, keep the hand-written gtkw"
gtkwave::/File/Quit
