// Copyright 2019- RSD contributors / CA2026 experiment BPW-8 v2 (D-048).
// Licensed under the Apache License, Version 2.0, see LICENSE for details.
//
// Tiny TAGE direction predictor (~4 Kbit):
//   Base  : 512 x 2b                = 1024b   (hist 0)
//   T1    : 128 x (3+8+1+1)         = 1664b   (hist 5)  ctr+tag+u+v
//   T2    :  64 x (3+8+1+1)         =  832b   (hist 15)
//   T3    :  64 x (3+8+1+1)         =  832b   (hist 44)
//   Total                           = 4352b
//
// D-048 fixes vs D-041/D-045:
//   1. Gshare-matched 1-cycle registered table read (D-041 had an *extra* register
//      stage → direction lagged BTB/GH by one more cycle and trained garbage).
//   2. GH snapshot = regBrGlobalHistory (same as Gshare), not delayed.
//   3. Valid bit on tagged entries (no false hits on tag==0 after reset).
//   4. Useful-bit updates only when provider prediction != alt prediction.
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
    typedef logic [1:0] ProviderId;

    typedef struct packed {
        logic [2:0] ctr;
        TagPath tag;
        logic u;
        logic v;
    } TageEnt;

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

    // Registered table-read results (Gshare PHT-RAM latency)
    logic predReg[FETCH_WIDTH];
    ProviderId provReg[FETCH_WIDTH];

    logic [17:0] usefulClrCtr;

    always_ff @(posedge port.clk) begin
        if (port.rst) begin
            regBrGlobalHistory <= '0;
            usefulClrCtr <= '0;
            for (int i = 0; i < FETCH_WIDTH; i++) begin
                predReg[i] <= FALSE;
                provReg[i] <= '0;
            end
            for (int i = 0; i < BASE_N; i++)
                baseCtr[i] <= 2'b10;
            for (int i = 0; i < T1_N; i++)
                t1[i] <= '{ctr: 3'b100, tag: '0, u: 1'b0, v: 1'b0};
            for (int i = 0; i < T2_N; i++)
                t2[i] <= '{ctr: 3'b100, tag: '0, u: 1'b0, v: 1'b0};
            for (int i = 0; i < T3_N; i++)
                t3[i] <= '{ctr: 3'b100, tag: '0, u: 1'b0, v: 1'b0};
        end
        else begin
            regBrGlobalHistory <= nextBrGlobalHistory;
            usefulClrCtr <= usefulClrCtr + 18'd1;

            // Latch lookups for next cycle using final nextBrGlobalHistory
            // (same indexing GH for all slots as Gshare's phtRA).
            for (int i = 0; i < FETCH_WIDTH; i++) begin
                automatic PC_Path ppc = pcIn + i * INSN_BYTE_WIDTH;
                automatic BranchGlobalHistoryPath gh = nextBrGlobalHistory;
                automatic BaseIdx bi = BaseIndex(ppc);
                automatic T1Idx i1 = T1Index(ppc, gh);
                automatic T2Idx i2 = T2Index(ppc, gh);
                automatic T3Idx i3 = T3Index(ppc, gh);
                automatic logic hit1 = t1[i1].v && (t1[i1].tag == T1Tag(ppc, gh));
                automatic logic hit2 = t2[i2].v && (t2[i2].tag == T2Tag(ppc, gh));
                automatic logic hit3 = t3[i3].v && (t3[i3].tag == T3Tag(ppc, gh));
                automatic logic basePred = baseCtr[bi][1];

                if (hit3) begin
                    predReg[i] <= CtrTaken(t3[i3].ctr);
                    provReg[i] <= 2'd3;
                end
                else if (hit2) begin
                    predReg[i] <= CtrTaken(t2[i2].ctr);
                    provReg[i] <= 2'd2;
                end
                else if (hit1) begin
                    predReg[i] <= CtrTaken(t1[i1].ctr);
                    provReg[i] <= 2'd1;
                end
                else begin
                    predReg[i] <= basePred;
                    provReg[i] <= 2'd0;
                end
            end

            if (usefulClrCtr == '0) begin
                for (int i = 0; i < T1_N; i++) t1[i].u <= 1'b0;
                for (int i = 0; i < T2_N; i++) t2[i].u <= 1'b0;
                for (int i = 0; i < T3_N; i++) t3[i].u <= 1'b0;
            end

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
                    automatic logic hit1 = t1[i1].v && (t1[i1].tag == g1);
                    automatic logic hit2 = t2[i2].v && (t2[i2].tag == g2);
                    automatic logic hit3 = t3[i3].v && (t3[i3].tag == g3);
                    automatic logic basePred = baseCtr[bi][1];
                    automatic logic provPred;
                    automatic logic altPred;

                    // Provider / alt at update time (for useful bit)
                    unique case (prov)
                        2'd3: begin
                            provPred = CtrTaken(t3[i3].ctr);
                            altPred = hit2 ? CtrTaken(t2[i2].ctr)
                                   : (hit1 ? CtrTaken(t1[i1].ctr) : basePred);
                        end
                        2'd2: begin
                            provPred = CtrTaken(t2[i2].ctr);
                            altPred = hit1 ? CtrTaken(t1[i1].ctr) : basePred;
                        end
                        2'd1: begin
                            provPred = CtrTaken(t1[i1].ctr);
                            altPred = basePred;
                        end
                        default: begin
                            provPred = basePred;
                            altPred = basePred;
                        end
                    endcase

                    unique case (prov)
                        2'd0: baseCtr[bi] <= taken ? BaseInc(baseCtr[bi]) : BaseDec(baseCtr[bi]);
                        2'd1: begin
                            t1[i1].ctr <= taken ? CtrInc(t1[i1].ctr) : CtrDec(t1[i1].ctr);
                            if (provPred != altPred)
                                t1[i1].u <= mis ? 1'b0 : 1'b1;
                        end
                        2'd2: begin
                            t2[i2].ctr <= taken ? CtrInc(t2[i2].ctr) : CtrDec(t2[i2].ctr);
                            if (provPred != altPred)
                                t2[i2].u <= mis ? 1'b0 : 1'b1;
                        end
                        default: begin
                            t3[i3].ctr <= taken ? CtrInc(t3[i3].ctr) : CtrDec(t3[i3].ctr);
                            if (provPred != altPred)
                                t3[i3].u <= mis ? 1'b0 : 1'b1;
                        end
                    endcase

                    if (mis) begin
                        if (prov < 2'd1 && (!t1[i1].v || t1[i1].u == 1'b0)) begin
                            t1[i1].tag <= g1;
                            t1[i1].ctr <= taken ? 3'b100 : 3'b011;
                            t1[i1].u <= 1'b0;
                            t1[i1].v <= 1'b1;
                        end
                        else if (prov < 2'd2 && (!t2[i2].v || t2[i2].u == 1'b0)) begin
                            t2[i2].tag <= g2;
                            t2[i2].ctr <= taken ? 3'b100 : 3'b011;
                            t2[i2].u <= 1'b0;
                            t2[i2].v <= 1'b1;
                        end
                        else if (prov < 2'd3 && (!t3[i3].v || t3[i3].u == 1'b0)) begin
                            t3[i3].tag <= g3;
                            t3[i3].ctr <= taken ? 3'b100 : 3'b011;
                            t3[i3].u <= 1'b0;
                            t3[i3].v <= 1'b1;
                        end
                        else begin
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
            updateHistory[i] = FALSE;
            brPredTaken[i] = predReg[i] && next.btbHit[i];
        end

        for (int i = 0; i < FETCH_WIDTH; i++) begin
            updateHistory[i] = next.btbHit[i] && next.readIsCondBr[i] &&
                next.updateBrHistory[i];
            if (updateHistory[i]) begin
                nextBrGlobalHistory = (nextBrGlobalHistory << 1) | brPredTaken[i];
                if (brPredTaken[i])
                    break;
            end
        end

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

        next.brPredTaken = brPredTaken;
        next.brGlobalHistory = brGlobalHistory;
        for (int i = 0; i < FETCH_WIDTH; i++)
            next.phtPrevValue[i] = PHT_EntryPath'(provReg[i]);
    end

endmodule : Tage
