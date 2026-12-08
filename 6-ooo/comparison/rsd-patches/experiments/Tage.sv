// Copyright 2019- RSD contributors / CA2026 experiment BPW-8.
// Licensed under the Apache License, Version 2.0, see LICENSE for details.
//
// Tiny TAGE direction predictor (4 Kbit storage budget, D-041):
//   Base  : 512 x 2b              = 1024b   (hist 0)
//   T1    : 128 x (3+8+1)         = 1536b   (hist 5)
//   T2    :  64 x (3+8+1)         =  768b   (hist 15)
//   T3    :  64 x (3+8+1)         =  768b   (hist 44)
//   Total                         = 4096b
//
// Prediction latency matches Gshare (1-cycle registered table read).
// phtPrevValue carries the provider id (0=base..3=T3), not a counter snapshot.
//

import BasicTypes::*;
import MemoryMapTypes::*;
import FetchUnitTypes::*;

module Tage(
    NextPCStageIF.BranchPredictor port,
    FetchStageIF.BranchPredictor next,
    ControllerIF.BranchPredictor ctrl
);

    localparam BASE_N = 512;
    localparam T1_N = 128;
    localparam T2_N = 64;
    localparam T3_N = 64;
    localparam BASE_W = $clog2(BASE_N);
    localparam T1_W = $clog2(T1_N);
    localparam T2_W = $clog2(T2_N);
    localparam T3_W = $clog2(T3_N);
    localparam TAG_W = 8;
    localparam H1 = 5;
    localparam H2 = 15;
    localparam H3 = 44;

    typedef logic [BASE_W-1:0] BaseIdx;
    typedef logic [T1_W-1:0] T1Idx;
    typedef logic [T2_W-1:0] T2Idx;
    typedef logic [T3_W-1:0] T3Idx;
    typedef logic [TAG_W-1:0] TagPath;
    typedef logic [1:0] ProviderId; // 0=base,1=T1,2=T2,3=T3

    typedef struct packed {
        logic [2:0] ctr;
        TagPath tag;
        logic u;
    } TageEnt;

    // Storage (register arrays; Verilator IPC probe / soft FPGA map)
    logic [1:0] baseCtr[BASE_N];
    TageEnt t1[T1_N];
    TageEnt t2[T2_N];
    TageEnt t3[T3_N];

    function automatic logic [63:0] FoldHist(
        BranchGlobalHistoryPath gh,
        int unsigned histLen,
        int unsigned outW
    );
        logic [63:0] acc, chunk;
        int unsigned pos;
        acc = '0;
        pos = 0;
        while (pos < histLen) begin
            chunk = '0;
            for (int unsigned b = 0; b < outW; b++) begin
                if (pos + b < histLen && (pos + b) < BRANCH_GLOBAL_HISTORY_BIT_WIDTH)
                    chunk[b] = gh[pos + b];
            end
            acc ^= chunk;
            pos += outW;
        end
        return acc;
    endfunction

    function automatic BaseIdx BaseIndex(PC_Path pc);
        return BaseIdx'(pc[INSN_ADDR_BIT_WIDTH +: BASE_W]);
    endfunction

    function automatic T1Idx T1Index(PC_Path pc, BranchGlobalHistoryPath gh);
        return T1Idx'(pc[INSN_ADDR_BIT_WIDTH +: T1_W]) ^ T1Idx'(FoldHist(gh, H1, T1_W));
    endfunction
    function automatic T2Idx T2Index(PC_Path pc, BranchGlobalHistoryPath gh);
        return T2Idx'(pc[INSN_ADDR_BIT_WIDTH +: T2_W]) ^ T2Idx'(FoldHist(gh, H2, T2_W));
    endfunction
    function automatic T3Idx T3Index(PC_Path pc, BranchGlobalHistoryPath gh);
        return T3Idx'(pc[INSN_ADDR_BIT_WIDTH +: T3_W]) ^ T3Idx'(FoldHist(gh, H3, T3_W));
    endfunction

    function automatic TagPath T1Tag(PC_Path pc, BranchGlobalHistoryPath gh);
        return TagPath'(pc[INSN_ADDR_BIT_WIDTH + T1_W +: TAG_W]) ^ TagPath'(FoldHist(gh, H1, TAG_W));
    endfunction
    function automatic TagPath T2Tag(PC_Path pc, BranchGlobalHistoryPath gh);
        return TagPath'(pc[INSN_ADDR_BIT_WIDTH + T2_W +: TAG_W]) ^ TagPath'(FoldHist(gh, H2, TAG_W));
    endfunction
    function automatic TagPath T3Tag(PC_Path pc, BranchGlobalHistoryPath gh);
        return TagPath'(pc[INSN_ADDR_BIT_WIDTH + T3_W +: TAG_W]) ^ TagPath'(FoldHist(gh, H3, TAG_W));
    endfunction

    function automatic logic CtrTaken(logic [2:0] c);
        return c[2];
    endfunction
    function automatic logic [2:0] CtrInc(logic [2:0] c);
        return (c == 3'b111) ? c : c + 3'd1;
    endfunction
    function automatic logic [2:0] CtrDec(logic [2:0] c);
        return (c == 3'b000) ? c : c - 3'd1;
    endfunction
    function automatic logic [1:0] BaseInc(logic [1:0] c);
        return (c == 2'b11) ? c : c + 2'd1;
    endfunction
    function automatic logic [1:0] BaseDec(logic [1:0] c);
        return (c == 2'b00) ? c : c - 2'd1;
    endfunction

    PC_Path pcIn;
    logic stall, clear;

    BranchGlobalHistoryPath nextBrGlobalHistory, regBrGlobalHistory;
    BranchGlobalHistoryPath brGlobalHistory[FETCH_WIDTH];

    logic brPredTaken[FETCH_WIDTH];
    logic updateHistory[FETCH_WIDTH];
    PHT_EntryPath providerOut[FETCH_WIDTH];

    // 1-cycle registered prediction (match Gshare/BTB latency)
    logic brPredTakenReg[FETCH_WIDTH];
    PHT_EntryPath providerReg[FETCH_WIDTH];
    BranchGlobalHistoryPath brGlobalHistoryReg[FETCH_WIDTH];

    // Combo prediction for current pcIn / GH (registered next cycle)
    logic brPredTakenComb[FETCH_WIDTH];
    PHT_EntryPath providerComb[FETCH_WIDTH];

    // Useful-bit clear timer
    logic [17:0] usefulClrCtr;

    // Reset index for table init
    logic [9:0] resetIndex;

    always_ff @(posedge port.clk) begin
        if (port.rstStart)
            resetIndex <= '0;
        else
            resetIndex <= resetIndex + 10'd1;
    end

    always_ff @(posedge port.clk) begin
        if (port.rst) begin
            regBrGlobalHistory <= '0;
            usefulClrCtr <= '0;
            for (int i = 0; i < FETCH_WIDTH; i++) begin
                brPredTakenReg[i] <= FALSE;
                providerReg[i] <= '0;
                brGlobalHistoryReg[i] <= '0;
            end
            // Weakly taken-ish base (match RSD PHT init mid+1 style → 2'b10)
            for (int i = 0; i < BASE_N; i++)
                baseCtr[i] <= 2'b10;
            for (int i = 0; i < T1_N; i++)
                t1[i] <= '{ctr: 3'b100, tag: '0, u: 1'b0};
            for (int i = 0; i < T2_N; i++)
                t2[i] <= '{ctr: 3'b100, tag: '0, u: 1'b0};
            for (int i = 0; i < T3_N; i++)
                t3[i] <= '{ctr: 3'b100, tag: '0, u: 1'b0};
        end
        else begin
            regBrGlobalHistory <= nextBrGlobalHistory;
            usefulClrCtr <= usefulClrCtr + 18'd1;

            for (int i = 0; i < FETCH_WIDTH; i++) begin
                brPredTakenReg[i] <= brPredTakenComb[i];
                providerReg[i] <= providerComb[i];
                brGlobalHistoryReg[i] <= brGlobalHistory[i];
            end

            // Periodic useful clear (~every 256K cycles)
            if (usefulClrCtr == '0) begin
                for (int i = 0; i < T1_N; i++) t1[i].u <= 1'b0;
                for (int i = 0; i < T2_N; i++) t2[i].u <= 1'b0;
                for (int i = 0; i < T3_N; i++) t3[i].u <= 1'b0;
            end

            // Updates from execute results (speculative train, like RSD)
            for (int i = 0; i < INT_ISSUE_WIDTH; i++) begin
                if (port.brResult[i].valid && port.brResult[i].isCondBr) begin
                    automatic PC_Path bpc = port.brResult[i].brAddr;
                    automatic BranchGlobalHistoryPath bgh = port.brResult[i].globalHistory;
                    automatic logic taken = port.brResult[i].execTaken;
                    automatic logic mis = port.brResult[i].mispred;
                    automatic ProviderId prov = ProviderId'(port.brResult[i].phtPrevValue[1:0]);
                    automatic BaseIdx bi = BaseIndex(bpc);
                    automatic T1Idx i1 = T1Index(bpc, bgh);
                    automatic T2Idx i2 = T2Index(bpc, bgh);
                    automatic T3Idx i3 = T3Index(bpc, bgh);
                    automatic TagPath g1 = T1Tag(bpc, bgh);
                    automatic TagPath g2 = T2Tag(bpc, bgh);
                    automatic TagPath g3 = T3Tag(bpc, bgh);

                    // Provider counter update
                    unique case (prov)
                        2'd0: baseCtr[bi] <= taken ? BaseInc(baseCtr[bi]) : BaseDec(baseCtr[bi]);
                        2'd1: begin
                            t1[i1].ctr <= taken ? CtrInc(t1[i1].ctr) : CtrDec(t1[i1].ctr);
                            if (!mis) t1[i1].u <= 1'b1;
                        end
                        2'd2: begin
                            t2[i2].ctr <= taken ? CtrInc(t2[i2].ctr) : CtrDec(t2[i2].ctr);
                            if (!mis) t2[i2].u <= 1'b1;
                        end
                        default: begin
                            t3[i3].ctr <= taken ? CtrInc(t3[i3].ctr) : CtrDec(t3[i3].ctr);
                            if (!mis) t3[i3].u <= 1'b1;
                        end
                    endcase

                    // Allocate on mispredict toward a longer table
                    if (mis) begin
                        if (prov < 2'd1 && t1[i1].u == 1'b0) begin
                            t1[i1].tag <= g1;
                            t1[i1].ctr <= taken ? 3'b100 : 3'b011;
                            t1[i1].u <= 1'b0;
                        end
                        else if (prov < 2'd2 && t2[i2].u == 1'b0) begin
                            t2[i2].tag <= g2;
                            t2[i2].ctr <= taken ? 3'b100 : 3'b011;
                            t2[i2].u <= 1'b0;
                        end
                        else if (prov < 2'd3 && t3[i3].u == 1'b0) begin
                            t3[i3].tag <= g3;
                            t3[i3].ctr <= taken ? 3'b100 : 3'b011;
                            t3[i3].u <= 1'b0;
                        end
                        else begin
                            // Steal: clear useful on candidate longer entries
                            if (prov < 2'd1) t1[i1].u <= 1'b0;
                            else if (prov < 2'd2) t2[i2].u <= 1'b0;
                            else if (prov < 2'd3) t3[i3].u <= 1'b0;
                        end
                    end
                end
            end
        end
    end

    always_comb begin
        stall = ctrl.ifStage.stall;
        clear = ctrl.ifStage.clear;
        pcIn = port.predNextPC;
        nextBrGlobalHistory = regBrGlobalHistory;

        for (int i = 0; i < FETCH_WIDTH; i++) begin
            brGlobalHistory[i] = regBrGlobalHistory;
            brPredTakenComb[i] = FALSE;
            providerComb[i] = '0;
            updateHistory[i] = FALSE;
            brPredTaken[i] = brPredTakenReg[i];
            providerOut[i] = providerReg[i];
        end

        // Combinational predict for *next* cycle's registered outputs
        begin
            automatic BranchGlobalHistoryPath ghWalk = regBrGlobalHistory;
            for (int i = 0; i < FETCH_WIDTH; i++) begin
                automatic PC_Path ppc = pcIn + i * INSN_BYTE_WIDTH;
                automatic BaseIdx bi = BaseIndex(ppc);
                automatic T1Idx i1 = T1Index(ppc, ghWalk);
                automatic T2Idx i2 = T2Index(ppc, ghWalk);
                automatic T3Idx i3 = T3Index(ppc, ghWalk);
                automatic TagPath g1 = T1Tag(ppc, ghWalk);
                automatic TagPath g2 = T2Tag(ppc, ghWalk);
                automatic TagPath g3 = T3Tag(ppc, ghWalk);
                automatic logic hit1 = (t1[i1].tag == g1);
                automatic logic hit2 = (t2[i2].tag == g2);
                automatic logic hit3 = (t3[i3].tag == g3);
                automatic logic pred;
                automatic ProviderId prov;

                if (hit3) begin
                    prov = 2'd3; pred = CtrTaken(t3[i3].ctr);
                end
                else if (hit2) begin
                    prov = 2'd2; pred = CtrTaken(t2[i2].ctr);
                end
                else if (hit1) begin
                    prov = 2'd1; pred = CtrTaken(t1[i1].ctr);
                end
                else begin
                    prov = 2'd0; pred = baseCtr[bi][1];
                end

                brPredTakenComb[i] = pred;
                providerComb[i] = PHT_EntryPath'(prov);

                // Speculative GH walk for later slots (same as Gshare)
                updateHistory[i] = next.btbHit[i] && next.readIsCondBr[i] && next.updateBrHistory[i];
                // Use *registered* prediction for GH (aligned with BTB), like Gshare
                if (next.btbHit[i] && next.readIsCondBr[i] && next.updateBrHistory[i]) begin
                    nextBrGlobalHistory = (nextBrGlobalHistory << 1) | brPredTakenReg[i];
                    if (brPredTakenReg[i])
                        break;
                end
                // Also advance ghWalk for combo multi-slot (for providerComb of slot i+1)
                if (next.btbHit[i] && next.readIsCondBr[i] && next.updateBrHistory[i]) begin
                    ghWalk = (ghWalk << 1) | pred;
                    if (pred)
                        break;
                end
            end
        end

        // Mispredict GH recovery
        for (int i = 0; i < INT_ISSUE_WIDTH; i++) begin
            if (port.brResult[i].valid && port.brResult[i].mispred) begin
                if (port.brResult[i].isCondBr) begin
                    nextBrGlobalHistory =
                        (port.brResult[i].globalHistory << 1) | port.brResult[i].execTaken;
                end
                else begin
                    nextBrGlobalHistory = port.brResult[i].globalHistory;
                end
            end
        end

        // Direction only counts when BTB hits (RSD convention)
        for (int i = 0; i < FETCH_WIDTH; i++) begin
            next.brPredTaken[i] = brPredTakenReg[i] && next.btbHit[i];
        end
        next.brGlobalHistory = brGlobalHistoryReg;
        next.phtPrevValue = providerReg;
    end

endmodule : Tage
