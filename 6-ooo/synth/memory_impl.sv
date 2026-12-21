// SPDX-License-Identifier: MIT
// For place and route (impl.tcl), which takes no black box: a stand-in for the test bench's main memory. Its outputs come
// from registers that every input bit reaches, so nothing of the core is optimized away; it is not a memory and is small
// (about 200 flip-flops) next to the core.
module MainMemory(
  input clock, reset, output io_req_ready, input io_req_valid, input [31:0] io_req_bits_addr, input io_req_bits_write,
  input [63:0] io_req_bits_data, output io_resp_valid, output [63:0] io_resp_bits_data, output [1:0] io_resp_bits_serial,
  output io_writeDone_valid, output [1:0] io_writeDone_bits, io_nextSerial, io_nextWriteSerial,
  input io_init_valid, input [31:0] io_init_bits_addr, input [63:0] io_init_bits_data);
  reg [63:0] data;
  reg [8:0]  ctl;
  always @(posedge clock) begin
    data <= {data[62:0], data[63]} ^ io_req_bits_data ^ {io_req_bits_addr, io_req_bits_addr} ^ io_init_bits_data
            ^ {io_init_bits_addr, io_init_bits_addr};
    ctl  <= {ctl[7:0], ctl[8]} ^ {6'd0, io_req_valid, io_req_bits_write, io_init_valid} ^ {9{reset}};
  end
  assign io_resp_bits_data = data;
  assign {io_req_ready, io_resp_valid, io_resp_bits_serial, io_writeDone_valid, io_writeDone_bits, io_nextSerial,
    io_nextWriteSerial} = {ctl, ctl[2:0]};
endmodule
