// SPDX-License-Identifier: MIT
// The main memory is a black box: it is the test bench's model, not a part of the design that is measured.
(* black_box *) module MainMemory(
  input clock, reset, output io_req_ready, input io_req_valid, input [31:0] io_req_bits_addr, input io_req_bits_write,
  input [63:0] io_req_bits_data, output io_resp_valid, output [63:0] io_resp_bits_data, output [1:0] io_resp_bits_serial,
  output io_writeDone_valid, output [1:0] io_writeDone_bits, io_nextSerial, io_nextWriteSerial,
  input io_init_valid, input [31:0] io_init_bits_addr, input [63:0] io_init_bits_data);
endmodule
