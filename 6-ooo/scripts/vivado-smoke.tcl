# Batch smoke after Vivado 2024.2 is installed (D-006).
# Usage: vivado -mode batch -source scripts/vivado-smoke.tcl
create_project -in_memory -part xc7z020clg484-1
puts "Vivado smoke OK: part xc7z020clg484-1"
close_project
exit 0
