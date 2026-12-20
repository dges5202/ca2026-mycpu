// SPDX-License-Identifier: MIT
// The core and its devices for Vivado: the trace outputs of the test bench are left open, so what only feeds them goes away.
module synth_top(input clock, input reset, input active, input rxd, output txd, output exit_valid, output [7:0] exit_code);
  CoreSystem soc(
    .clock(clock), .reset(reset), .io_active(active), .io_rxd(rxd), .io_txd(txd),
    .io_exit_valid(exit_valid), .io_exit_bits(exit_code),
    .io_memInit_valid(1'b0), .io_memInit_bits_addr(32'd0), .io_memInit_bits_data(64'd0), .io_memInit_bits_dataSide(1'b0));
endmodule
