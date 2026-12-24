package com.bunny.darktonedawlite.desktop;
import com.bunny.darktonedawlite.engine.*;
import javax.sound.sampled.*;
import javax.swing.*;
import javax.swing.border.*;
import java.awt.*;
import java.awt.event.*;
import java.awt.image.BufferedImage;
import java.io.*;
import java.nio.file.*;
import java.util.*;
import java.util.List;
import java.util.function.*;
import java.util.concurrent.*;
import java.util.zip.*;

/** StaticBlack DAW desktop (Windows + Linux) v3.39x — Pattern, Keys,
 *  Synth (260 free sounds), Piano Roll, Playlist, Instruments, Effects,
 *  Vocals, Loops, Mixer, DJ Decks, Project. Same project files as the phone.
 *  Free DAW for goth/industrial/hellektro/aggrotech/EBM/emo metal.
 *  Keys | Synth switch chooses what the computer keyboard plays. */
public class Main {
    static final String VERSION = "3.39x";
    // Fixed square size: the grid itself grows with 16/32/64 and
    // scrolls sideways. Never squeeze more steps into the same
    // width (that made the sound longer but the grid no bigger).
    static final int GRID_CELL_W = 44, GRID_HEADER_H = 20, ROLL_CELL_W = 36;
    static final String[] TAB_NAMES = {"Pattern","Keys","Synth","Piano Roll","Playlist","Instruments","Effects","Vocals","Loops","Mixer","DJ Decks","Project"};
    static final int TAB_PATTERN=0, TAB_KEYS=1, TAB_SYNTH=2, TAB_ROLL=3, TAB_PLAYLIST=4,
        TAB_INSTRUMENTS=5, TAB_EFFECTS=6, TAB_VOCALS=7, TAB_LOOPS=8, TAB_MIXER=9, TAB_DJ=10, TAB_PROJECT=11;
    Project project = DemoProject.INSTANCE.create();
    RenderSession session;
    volatile boolean playing = false;
    Thread audioThread;
    // Thread generations (v3.37): Stop then Play quickly used
    // to resurrect the old audio thread (it saw playing=true
    // again) so TWO threads rendered/wrote at once — the
    // second play came out staticky and could crash. Each
    // spawn captures a generation; only the current one runs.
    volatile int audioGen = 0;
    volatile boolean audioThreadExiting = false;
    boolean pendingAudioRestart = false;
    volatile int monitorGen = 0;
    boolean pendingMonitorRestart = false;
    volatile int micGen = 0;
    float[] monitorOutBuf = new float[0];
    volatile SourceDataLine previewLine = null;
    volatile int previewGen = 0;
    // Crash fix (Dec 17 2026): loading a demo/template/loop/project
    // mutated the project on the UI thread while the audio thread
    // was iterating those same lists to play — a race. Loads now
    // mutate under this lock, and the audio thread renders each
    // block under it, so the two can never overlap.
    final Object audioLock = new Object();
    void withAudioLock(Runnable r){ synchronized(audioLock){ r.run(); } }
    int selRow = 5, octave = 4, selPattern = 0, selTrack = 0, selClip = -1, selAudioClip = -1;
    final Map<String,float[]> vocalAudio = new LinkedHashMap<>();
    final Map<String,float[]> clipAudio = new LinkedHashMap<>();
    final Map<String,float[]> sampleAudio = new LinkedHashMap<>();
    JFrame frame; JTabbedPane tabs; JLabel status = new JLabel("Ready — tap Pattern, Keys, Loops or Vocals to start.");
    JComboBox<String> patternBox, gridLenBox;
    JSpinner bpmSpin;
    final Map<Character,Integer> keyMap = new HashMap<>();
    final Set<Character> held = new HashSet<>();
    static final String WHITE = "asdfghjkl;'";
    static final String BLACK = "qwertyuiop";
    static final int[] WHITE_OFF = {0,2,4,5,7,9,11,12,14,16,17};
    static final int[] BLACK_OFF = {1,3,-1,6,8,10,-1,13,15,-1};
    // record state
    SimpleRecordSession simpleSession; TakeResult lastTake;
    TakeMode takeMode = TakeMode.LAYER; QuantizeStrength quantize = QuantizeStrength.LIGHT;
    boolean countIn = true, metronome = false, recordArm = false;
    int overdubLayer = -1;
    StepInputState stepInput = new StepInputState(); boolean stepInputOn = false;
    NoteEvent carryBlock; String carrySetting = "Whole block sound";
    UserSoundPreset shapeClipboard; NoteEvent blockClipboard;
    // vocal record state
    volatile boolean micRecording = false; String micKind = ""; Thread micThread;
    // Hear Myself Live (v3.35): mic -> chosen vocal row's whole
    // live stack -> same output as grid/synth/decks. One shared
    // mic stream: recording taps the raw voice from the same
    // blocks the monitor hears, so Record + Hear Myself work
    // together and the take stays the clean original.
    volatile boolean hearMyself = false, hearMyselfWarned = false;
    volatile float hearMyselfLevel = 0.8f;
    final LiveMonitorProcessor monitorProc = new LiveMonitorProcessor(48000);
    final LiveMonitorRing monitorRing = new LiveMonitorRing(16384);
    Thread monitorThread; volatile boolean monitorOnlyAudio = false;
    volatile float monitorInputPeak = 0f;
    final Object micTapLock = new Object();
    volatile boolean recTapActive = false, micTapMode = false;
    float[] recTapBuf = new float[48000*10]; int recTapLen = 0;
    boolean vocalAloneCountIn = false, vocalAloneMetronome = false, vocalOverCountIn = true;
    int beatboxBars = 1; boolean beatboxKeepClip = true, beatboxMetronome = true;
    final Map<BeatboxKind,InstrumentId> beatboxRows = new EnumMap<>(BeatboxKind.class);
    MixCapture mixCapture; volatile boolean capturingMix = false;
    // DJ Decks (v3.31): decks mix over the song through the same
    // output. transportPlaying = the song/grid lane is playing;
    // decksOnlyAudio = the audio thread runs only for the decks
    // (song lane silent, pattern untouched) until Play or Exit.
    final DjMixer djMixer = new DjMixer();
    MixCapture djCapture; volatile boolean capturingDj = false;
    volatile boolean transportPlaying = false, decksOnlyAudio = false;
    javax.swing.Timer djTimer;
    final JLabel[] djPosLabels = new JLabel[2];
    final JSlider[] djSeekSliders = new JSlider[2];
    final JButton[] djPlayBtns = new JButton[2];
    final DjPlatterPanel[] djPlatters = new DjPlatterPanel[2];
    final DjWaveformPanel[] djWaveforms = new DjWaveformPanel[2];
    JButton djRecordBtn;
    // synth state (v2.4.0): Keys | Synth target, sound, layers, songs
    boolean synthTarget = false; // false = Keys, true = Synth
    SynthPatch synthPatch = SynthPresets.INSTANCE.byName("Cathedral Scream Lead");
    LayeredSynth synthLayered = null;
    boolean synthLayersOn = false;
    String synthBrowserCategory = "All", synthBrowserQuery = "";
    int synthBrowserScroll = 0;
    boolean synthRecording = false, synthRecordOverGrid = false;
    // Record Keys to Grid (Dec 20 2026): take + exact patch it
    // was played with, captured when Record was pressed.
    SimpleRecordSession gridSession = null;
    SynthPatch gridPatch = null;
    long synthRecordStartMs = 0;
    final List<SynthNote> synthRecorded = new ArrayList<>();
    final Map<Integer,long[]> synthHeld = new HashMap<>(); // midi -> {startMs, velBits}
    final Map<Integer,Float> synthHeldVel = new HashMap<>();
    // Live synth keys (v3.36): each key streams block by block
    // in the audio session — no whole-note pre-render, no
    // worker queue, and no dropped keys however fast they are
    // hammered or slid. Note-off starts the sound's own
    // release. Every key sounds at its pitch and time.
    static class SynthKeyState{ long bufferId=-1; boolean released=false; }
    final Map<Integer,SynthKeyState> synthKeyStates = new HashMap<>();
    // audio / MIDI settings (full-feature pass)
    int audioBufferFrames = 1024;
    String audioDeviceName = "";
    String audioInputDeviceName = "";
    javax.sound.midi.MidiDevice midiDevice;
    int midiLearnCc = -1; boolean midiLearning = false;
    // keys state
    boolean sustainOn = false, scaleLock = false, showLabels = true;
    int rootPc = 0, keyHeight = 190, visibleWhites = 11;
    // Synth key height (v3.38, Bunny Dec 23 2026): Full is the
    // usual tall keyboard; 2/3 makes the Synth keys two thirds
    // as tall so more of the tab fits on screen. Default Full.
    // Saved in the existing settings file (folders.txt in
    // ~/DarkToneDAWLite) as "synth-key-height full" or
    // "synth-key-height 2/3" — see loadFolderPrefs.
    boolean synthKeyHeightTwoThirds = false;
    String scaleName = "Minor";
    final Set<Integer> sustained = new HashSet<>();
    // piano roll
    int pianoTop = 83, pianoLen = 2;
    // undo
    final Deque<String> undoStack = new ArrayDeque<>(), redoStack = new ArrayDeque<>();
    // vocal grid rows + highlight/copy/paste (v2.4.2)
    boolean selectMode=false, vocalRowSelected=false;
    int selStep=0;
    GridSelectionRect selection=null;
    GridClipboard gridClipboard=null;
    VocalClip selVocalClip=null;
    // Voice clip editing (v3.26): chosen part + paste square in
    // screen squares (1 = first square), copied part, crossfade.
    VocalClipEdit.Clipboard clipClipboard=null;
    int clipPartFrom=1, clipPartTo=16, clipPasteAt=17, clipOwnPresetIdx=0;
    double clipCrossfade=0.5;
    JPanel patternGridPanel=null;
    // Touch/mouse selection (v3.21): edge auto-scroll while
    // highlighting + middle-drag pan + select by numbers.
    JScrollPane patternGridScroll=null;
    javax.swing.Timer selectAutoScroll=null;
    Point lastSelectPoint=null; boolean panningGrid=false;
    Point panStartPoint=null, panStartView=null;
    int dragRow=-1, dragStep=-1; boolean dragSelecting=false, justDraggedVocal=false;
    VocalClip dragVocalClip=null; int dragVocalGrabOffset=0;
    // full vocal panel on the grid + drag-and-drop (v2.4.3):
    // everything DarkFamiliar has except the AI assistant, which
    // stays in DarkFamiliar only.
    boolean vocalPanelOpen=false; int vocalPanelRow=0;
    // Voice-effect stack (v3.22): which layer the knobs edit.
    int selVocalLayer=0, addLayerPresetIdx=0, addLayerSavedIdx=0, selAudioLayer=0;
    // Held Tone / Long Tone panel on the grid (v2.4.4)
    boolean heldPanelOpen=false; int heldRow=0; NoteEvent heldNote=null;
    String heldSoundSearch="";
    boolean dragCopy=false, loopPreview=false, hearOriginal=false;
    int vocalStartsAtBar=0;
    NoteEvent dragMusicNote=null; int dragMusicFromRow=-1;
    boolean dragHighlight=false; int dragGrabRow=-1, dragGrabStep=-1;
    int dragGhostRow=-1, dragGhostStep=-1; boolean justDraggedBlock=false;
    SynthPatch morphTarget=null; double morphAmount=0.5;
    int recTrackIndex=0, recFromTab=0; double recStartStep=0;
    volatile boolean recStartCaptured=false;
    boolean screenshotMode=false;
    // Your folders (v3.23): Songs / Projects / Vocals / Exports
    // each remember their own folder + recent files.
    FolderPrefs folderPrefs = new FolderPrefs();
    // theme
    Color bg = new Color(18,14,22), panel = new Color(34,24,48), accent = new Color(255,60,90), fg = new Color(240,235,245);
    String themeName = "Violet Dark";
    final Map<Integer,Point> scrollPos = new HashMap<>();
    boolean refreshing = false;

    public static void main(String[] args) throws Exception {
        if (args.length>0 && args[0].equals("--selftest")) { selftest(); return; }
        if (args.length>2 && args[0].equals("--screenshot")) {
            Main m = new Main(); m.screenshotMode=true;
            int tab = Integer.parseInt(args[1]);
            if(args.length>3 && args[3].equals("twothirds"))
                m.synthKeyHeightTwoThirds = true;
            if(tab==0) m.seedScreenshot();
            m.build();
            SwingUtilities.invokeAndWait(() -> { m.tabs.setSelectedIndex(tab); m.frame.setSize(1600,1200); m.frame.validate(); });
            Thread.sleep(600);
            BufferedImage img = new BufferedImage(1600,1200,BufferedImage.TYPE_INT_RGB);
            SwingUtilities.invokeAndWait(() -> m.frame.getContentPane().paintAll(img.createGraphics()));
            javax.imageio.ImageIO.write(img,"png",new File(args[2]));
            System.out.println("SHOT_OK "+args[2]); System.exit(0);
        }
        SwingUtilities.invokeLater(() -> new Main().build());
    }
    static void selftest() {
        Project p = DemoProject.INSTANCE.create();
        float[] audio = Engine.INSTANCE.renderProject(p, Map.of(), Map.of(), Map.of(), Map.of());
        double peak=0; for(float f:audio) peak=Math.max(peak,Math.abs(f));
        Project p2 = ProjectIO.INSTANCE.load(ProjectIO.INSTANCE.save(p));
        SynthSong synthProbe = new SynthSong("Probe", SynthPresets.INSTANCE.byName("Funeral Bell"),
            new ArrayList<>(List.of(new SynthNote(60,0.0,4.0,0.9f))), 140.0, 32, 0.85f, true, null, true);
        float[] synthAudio = DesktopSynth.INSTANCE.renderSong(synthProbe, 140.0);
        double synthPeak=0; for(float f:synthAudio) synthPeak=Math.max(synthPeak,Math.abs(f));
        // Uncapped rows probe: 70 rows save/load, render and export.
        Project manyRows = new Project(); manyRows.setName("Many rows"); manyRows.setBpm(140.0);
        Pattern manyPat = new Pattern("Many",16,new ArrayList<>());
        for(int i=0;i<70;i++){ Channel mc=Channel.Companion.defaultFor(InstrumentId.values()[i%InstrumentId.values().length]);
            mc.getNotes().add(new NoteEvent(0,1,mc.getInstrument().getDefaultMidi(),0.8f,-1.0,0,0.0,0f,-1f,1.0,0f,null));
            manyPat.getChannels().add(mc); }
        manyRows.getPatterns().clear(); manyRows.getPatterns().add(manyPat);
        manyRows.getBlocks().add(new Block(0,0));
        int rowsRoundtrip = ProjectIO.INSTANCE.load(ProjectIO.INSTANCE.save(manyRows)).getPatterns().get(0).getChannels().size();
        float[] manyAudio = Engine.INSTANCE.renderProject(manyRows,Map.of(),Map.of(),Map.of(),Map.of());
        double manyPeak=0; for(float f:manyAudio) manyPeak=Math.max(manyPeak,Math.abs(f));
        int manyMidiTracks = MidiExport.INSTANCE.readInfo(MidiExport.INSTANCE.exportSong(manyRows)).getTrackCount();
        // Vocal grid rows + selection probe: 3 rows, block at step 32
        // on row 3, stem sounds, highlight copy/paste to step 64.
        Project vp = new Project(); vp.setBpm(120.0);
        VocalGridRows.INSTANCE.ensure(vp);
        VocalClip vc = new VocalClip("probe.wav",0,VocalPreset.CLEAN);
        vc.setDurationSteps(16.0); vp.getVocalClips().add(vc);
        VocalGridRows.INSTANCE.moveBlock(vp,vc,2,32.0);
        float[] tone = new float[48000];
        for(int i=0;i<tone.length;i++) tone[i]=(float)(Math.sin(2*Math.PI*220*i/48000.0)*0.5);
        float[] vstem = Engine.INSTANCE.renderVocalTrackStem(vp,
            vp.getVocalTracks().get(2).getId(),Map.of("probe.wav",tone),Map.of(),Map.of());
        double vocalPeak=0; for(float f:vstem) vocalPeak=Math.max(vocalPeak,Math.abs(f));
        int probeMusicRows = vp.getPatterns().get(0).getChannels().size();
        GridClipboard probeClip = GridSelection.INSTANCE.capture(vp,0,probeMusicRows,
            new GridSelectionRect(probeMusicRows+2,probeMusicRows+2,32,47));
        GridPasteResult probePaste = GridSelection.INSTANCE.paste(vp,0,probeMusicRows,
            probeClip,probeMusicRows,64,1);
        int vocalRowsProbe = vp.getVocalTracks().size();
        int selectionPasteProbe = probePaste.getSuccess()?vp.getVocalClips().size():-1;
        // v2.4.3 probe: full grid vocal panel inventory, drag move/
        // copy, live panel change next block, Hear Original bypass,
        // synth morph/mutate.
        int panelControls = GridVocalPanel.INSTANCE.getCONTROL_IDS().size();
        int panelParamFields = GridVocalPanel.INSTANCE.getPARAM_CONTROL_FIELDS().size();
        Project dp = new Project(); dp.setBpm(120.0);
        VocalGridRows.INSTANCE.ensure(dp);
        NoteEvent dragNote = new NoteEvent(0.0,1.0,36,0.9f,-1.0,0,0.0,0f,-1f,1.0,0f,null);
        dp.getPatterns().get(0).getChannels().get(0).getNotes().add(dragNote);
        boolean dragOk = GridDrag.INSTANCE.moveMusicBlock(dp,0,0,dragNote,1,16).getSuccess()
            && GridDrag.INSTANCE.copyMusicBlock(dp,0,1,dragNote,2,32).getSuccess();
        VocalClip dvc = new VocalClip("probe.wav",0,VocalPreset.CLEAN);
        dvc.setDurationSteps(64.0); dp.getVocalClips().add(dvc);
        VocalGridRows.INSTANCE.moveBlock(dp,dvc,0,0.0);
        RenderSession liveSession = new RenderSession(dp, Map.of("probe.wav",tone), Map.of(), Map.of());
        liveSession.setMode(PlayMode.SONG); liveSession.setLoopSong(false);
        liveSession.seekStep(0.0);
        float[] liveBefore = liveSession.renderBlock(24000);
        VocalParams dirty = dp.getVocalTracks().get(0).getParams();
        dirty.setDistortionAmount(0.95f); dirty.setMonster(0.9f);
        float[] liveAfter = liveSession.renderBlock(24000);
        double liveDiff=0; for(int i=0;i<liveBefore.length;i++){double d=liveBefore[i]-liveAfter[i]; liveDiff+=d*d;}
        liveDiff=Math.sqrt(liveDiff/liveBefore.length);
        liveSession.setVocalBypass(true);
        float[] bypassBlock = liveSession.renderBlock(24000);
        double bypassPeak=0; for(float f:bypassBlock) bypassPeak=Math.max(bypassPeak,Math.abs(f));
        SynthPatch morphProbe = DesktopSynth.INSTANCE.morphPatch(
            SynthPresets.INSTANCE.byName("Cathedral Scream Lead"),
            SynthPresets.INSTANCE.byName("Factory Reese Bass"),0.5f);
        SynthPatch mutateProbe = DesktopSynth.INSTANCE.mutatePatch(
            SynthPresets.INSTANCE.byName("Cathedral Scream Lead"),0.35f);
        // Loop Region probe: steps 9..16 replay, exact wrap.
        Project lp = new Project(); lp.setBpm(120.0);
        VocalGridRows.INSTANCE.ensure(lp);
        lp.getPatterns().get(0).getChannels().get(0).getNotes()
            .add(new NoteEvent(8.0,1.0,36,0.95f,-1.0,0,0.0,0f,-1f,1.0,0f,null));
        LoopRegion.INSTANCE.setFromUiNumbers(lp,9,16);
        RenderSession loopSession = new RenderSession(lp, Map.of(), Map.of(), Map.of());
        loopSession.setMode(PlayMode.PATTERN); loopSession.seekStep(0.0);
        double loopPeak=0; for(int i=0;i<40;i++){
            float[] b=loopSession.renderBlock(6000);
            for(float f:b) loopPeak=Math.max(loopPeak,Math.abs(f));
        }
        double loopPlayhead=loopSession.getPlayheadStep();
        boolean loopOk = loopPeak>0.01 && loopPlayhead>=8.0 && loopPlayhead<16.0;
        // v2.4.4 Held Tone probe: constant sustain, bend, presets,
        // MIDI pitch bend.
        Project hp = new Project(); hp.setBpm(120.0);
        NoteEvent heldProbe = new NoteEvent(0.0,32.0,50,0.9f);
        heldProbe.setHeldTone(HeldTone.INSTANCE.preset("Falling Doom").getSpec());
        hp.getPatterns().get(0).getChannels().get(7).getNotes().add(heldProbe);
        hp.getBlocks().add(new Block(0,0));
        float[] heldAudio = Engine.INSTANCE.renderProject(hp,Map.of(),Map.of(),Map.of(),Map.of());
        double heldLate=0; int heldFrom=3*48000*2, heldTo=Math.min(heldAudio.length,4*48000*2);
        for(int i=heldFrom;i<heldTo;i++) heldLate+=heldAudio[i]*heldAudio[i];
        heldLate=Math.sqrt(heldLate/Math.max(1,heldTo-heldFrom));
        byte[] heldMidi = MidiExport.INSTANCE.exportSong(hp);
        int bendEvents=0; for(byte b:heldMidi) if((b&0xF0)==0xE0) bendEvents++;
        boolean heldOk = heldLate>0.003 && bendEvents>=16
            && HeldTone.INSTANCE.getPRESETS().size()==5
            && Math.abs(HeldTone.INSTANCE.pitchAt(heldProbe.getHeldTone(),1.0)+12.0)<0.01;
        // v2.4.6 resource guard probe: undo size cap + voice cap.
        java.util.Deque<String> undoProbe=new java.util.ArrayDeque<>();
        String bigSnap="x".repeat(4*1024*1024);
        for(int i=0;i<60;i++){ undoProbe.push(bigSnap); UndoGuard.trim(undoProbe); }
        boolean guardOk = UndoGuard.totalChars(undoProbe)<=UndoGuard.MAX_CHARS
            && undoProbe.size()>=UndoGuard.KEEP_AT_LEAST
            && RenderSession.MAX_VOICES>=512;
        // v3.22 voice stack probe: add/reorder/bypass/remove,
        // presets as layers, bake keeps original, bake again,
        // own chorus/delay/reverb/ring/crush controls, pitch
        // correction scale + formant keep, save/load stack.
        Project sp=new Project(); sp.setBpm(120.0); VocalGridRows.INSTANCE.ensure(sp);
        VocalTrack st=sp.getVocalTracks().get(0);
        VocalStack.INSTANCE.ensure(st);
        int stackAdded=VocalStack.INSTANCE.addPreset(st,VocalPreset.HARPY_SHRIEK);
        VocalStack.INSTANCE.addPreset(st,VocalPreset.DEMON_GROWL);
        VocalStack.INSTANCE.move(st,2,-1);
        VocalStack.INSTANCE.setBypass(st,1,true);
        String stackOrder=VocalStack.INSTANCE.describe(VocalStack.INSTANCE.effective(st));
        float[] stackIn=tone.clone();
        float[] stackBaked=LiveVocalKt.bakeVocalStack(stackIn,
            VocalStack.INSTANCE.effective(st),120.0,48000);
        double stackPeak=0; for(float f:stackBaked) stackPeak=Math.max(stackPeak,Math.abs(f));
        boolean stackOriginalKept=true;
        for(int i=0;i<tone.length;i++) if(stackIn[i]!=tone[i]) stackOriginalKept=false;
        float[] monoBaked=new float[stackBaked.length/2];
        for(int i=0;i<monoBaked.length;i++) monoBaked[i]=(stackBaked[i*2]+stackBaked[i*2+1])/2f;
        java.util.List<VocalEffectLayer> again=new ArrayList<>();
        again.add(VocalEffectLayer.fromPreset(VocalPreset.WITCH_SHRIEK));
        float[] bakedTwice=LiveVocalKt.bakeVocalStack(monoBaked,again,120.0,48000);
        double twicePeak=0; for(float f:bakedTwice) twicePeak=Math.max(twicePeak,Math.abs(f));
        VocalParams own=VocalChain.INSTANCE.paramsFor(VocalPreset.CLASSIC_HELLEKTRO);
        own.setChorusAmount(0f); own.setDelayAmount(0f); own.setReverbAmount(2f);
        own.setRingModAmount(0f); own.setBitcrushAmount(2f);
        own.setCorrectionStrength(0.9f); own.setCorrectionSpeed(0.95f);
        own.setCorrectionKey(2); own.setCorrectionScale("Harmonic Minor");
        own.setFormantKeep(true); own.setPitchShift(7.0);
        Project sp2=ProjectIO.INSTANCE.load(ProjectIO.INSTANCE.save(sp));
        int stackRoundtrip=sp2.getVocalTracks().get(0).getEffectLayers().size();
        boolean stackOk=stackAdded==1 && st.getEffectLayers().size()==3
            && stackOrder.contains("Demon Growl (bypassed)")
            && stackPeak>0.01 && twicePeak>0.01 && stackOriginalKept
            && stackRoundtrip==3
            && StudioTools.INSTANCE.getCORRECTION_SCALES().size()==8
            && VocalPreset.values().length==57;
        // v3.24 Voice Pitcher probe: feminine up / masculine
        // down (pitch+formant together), breathiness + mix +
        // scream + compression heard in a bake, full-chain
        // variants, stack/bake keeps original, params roundtrip.
        Project vpp=new Project(); vpp.setBpm(120.0); VocalGridRows.INSTANCE.ensure(vpp);
        VocalTrack vpt=vpp.getVocalTracks().get(0); VocalStack.INSTANCE.ensure(vpt);
        int vppAt=VocalStack.INSTANCE.addPreset(vpt,VocalPreset.VOICE_PITCHER_FEMININE);
        VocalStack.INSTANCE.addPreset(vpt,VocalPreset.VOICE_PITCHER_AGGROTECH);
        VocalParams fem=VocalChain.INSTANCE.paramsFor(VocalPreset.VOICE_PITCHER_FEMININE);
        VocalParams masc=VocalChain.INSTANCE.paramsFor(VocalPreset.VOICE_PITCHER_MASCULINE);
        float[] vppIn=tone.clone();
        float[] vppBaked=LiveVocalKt.bakeVocalStack(vppIn,
            VocalStack.INSTANCE.effective(vpt),120.0,48000);
        double vppPeak=0; for(float fl:vppBaked) vppPeak=Math.max(vppPeak,Math.abs(fl));
        boolean vppKept=true;
        for(int i=0;i<tone.length;i++) if(vppIn[i]!=tone[i]) vppKept=false;
        Project vpp2=ProjectIO.INSTANCE.load(ProjectIO.INSTANCE.save(vpp));
        VocalParams femBack=vpp2.getVocalTracks().get(0).getEffectLayers().get(1).getParams();
        boolean pitcherOk=vppAt==1 && VoicePitcher.INSTANCE.getPRESETS().size()==9
            && fem.getPitchShift()>0 && fem.getFormantShift()>0 && fem.getBreathiness()>0
            && masc.getPitchShift()<0 && masc.getFormantShift()<0
            && vppPeak>0.01 && vppKept
            && Math.abs(femBack.getPitchShift()-fem.getPitchShift())<0.001
            && Math.abs(femBack.getBreathiness()-fem.getBreathiness())<0.001
            && vpp2.getVocalTracks().get(0).getEffectLayers().size()==3;
        // v3.25 Vocal Music Match probe: D minor music, off-grid
        // vocal block with leading silence -> key/sync/tone/level
        // matched, pattern notes untouched, still adjustable.
        Project mp=new Project(); mp.setBpm(140.0); VocalGridRows.INSTANCE.ensure(mp);
        Pattern mpat=mp.getPatterns().get(0);
        for(Channel mc:mpat.getChannels()){
            if(mc.getInstrument()==InstrumentId.BASS){
                mc.getNotes().add(new NoteEvent(0.0,4.0,38,0.95f));
                mc.getNotes().add(new NoteEvent(8.0,4.0,45,0.9f)); }
            if(mc.getInstrument()==InstrumentId.PAD){
                mc.getShape().setTone(0.4f); mc.setReverbSend(0.6f);
                for(int midi:new int[]{62,65,69}) mc.getNotes().add(new NoteEvent(0.0,16.0,midi,0.8f)); }
        }
        VocalTrack mt=mp.getVocalTracks().get(0); mt.setVolume(0.3f); mt.setSpeed(1.02);
        VocalClip mvc=new VocalClip("match.wav",0,VocalPreset.CLASSIC_HELLEKTRO);
        mvc.setDurationSteps(15.6); mp.getVocalClips().add(mvc);
        VocalGridRows.INSTANCE.moveBlock(mp,mvc,0,8.4);
        float[] matchAudio=new float[48000*2];
        for(int i=16800;i<matchAudio.length;i++) matchAudio[i]=(float)(Math.sin(2*Math.PI*220*i/48000.0)*0.4);
        int matchNotesBefore=0; for(Channel mc:mpat.getChannels()) matchNotesBefore+=mc.getNotes().size();
        VocalMusicMatch.Result mr=VocalMusicMatch.INSTANCE.apply(mp,mt,Map.of("match.wav",matchAudio));
        int matchNotesAfter=0; for(Channel mc:mpat.getChannels()) matchNotesAfter+=mc.getNotes().size();
        VocalParams matchParams=VocalStack.INSTANCE.effective(mt).get(0).getParams();
        matchParams.setCorrectionStrength(0.2f); // still adjustable after
        boolean matchOk=mr.getAnalysis().getHasMusic()
            && mr.getAnalysis().getKeyRoot()==2 && mr.getAnalysis().getMinor()
            && mvc.startStep(mp.getStepsPerBar())==8.0 && mvc.getDurationSteps()==16.0
            && mt.getSpeed()==1.0 && mr.getSilenceTrimmed()==1
            && matchParams.getCorrectionKey()==2 && matchParams.getCorrectionMinor()
            && matchParams.getToneEq()>0.05f && mt.getVolume()>0.45f
            && matchNotesBefore==matchNotesAfter
            && mr.getMessage().startsWith("Vocal Music Match:")
            && VocalMusicMatch.LABEL.equals("Vocal Music Match");

        // v3.26 voice clip editing probe: split, copy a part,
        // paste insert/overwrite/overlay, delete close-gap,
        // isolate a small part with its own effect, save/load.
        Project ep=new Project(); ep.setBpm(120.0); VocalGridRows.INSTANCE.ensure(ep);
        VocalClip ec=new VocalClip("edit.wav",0,VocalPreset.CLEAN);
        ec.setDurationSteps(32.0); ec.setTrimEndSec(4.0); ep.getVocalClips().add(ec);
        boolean editOk=VocalClipEdit.INSTANCE.splitAt(ep,ec,16.0).getOk()
            && ep.getVocalClips().size()==2;
        VocalClipEdit.Result ecopy=VocalClipEdit.INSTANCE.copyPart(ep,0,0.0,8.0);
        editOk=editOk && ecopy.getOk()
            && VocalClipEdit.INSTANCE.pasteInsert(ep,0,ecopy.getClipboard(),32.0).getOk()
            && VocalClipEdit.INSTANCE.pasteOverwrite(ep,0,ecopy.getClipboard(),8.0,0.5).getOk()
            && VocalClipEdit.INSTANCE.pasteOverlay(ep,0,ecopy.getClipboard(),24.0,0.5).getOk();
        VocalClipEdit.Result eiso=VocalClipEdit.INSTANCE.isolatePart(ep,0,4.0,8.0);
        editOk=editOk && eiso.getOk() && eiso.getClip()!=null && eiso.getClip().getOwnEffect();
        VocalStack.INSTANCE.replaceLayer(eiso.getClip(),0,
            VocalPreset.VOICE_PITCHER_FEMININE,
            VocalChain.INSTANCE.paramsFor(VocalPreset.VOICE_PITCHER_FEMININE));
        VocalStack.INSTANCE.syncToClips(ep,ep.getVocalTracks().get(0));
        editOk=editOk && eiso.getClip().getPreset()==VocalPreset.VOICE_PITCHER_FEMININE
            && VocalClipEdit.INSTANCE.deletePart(ep,0,28.0,32.0,true).getOk()
            && !VocalClipEdit.INSTANCE.deletePart(ep,0,200.0,208.0,false).getOk();
        Project epBack=ProjectIO.INSTANCE.load(ProjectIO.INSTANCE.save(ep));
        editOk=editOk && epBack.getVocalClips().size()==ep.getVocalClips().size()
            && epBack.getVocalClips().stream().anyMatch(c->c.getOwnEffect())
            && epBack.getVocalClips().stream().anyMatch(c->c.getFadeInSteps()==0.5)
            && GridVocalPanel.INSTANCE.getCONTROL_IDS().contains("clip-paste-overlay")
            && GridVocalPanel.INSTANCE.getCONTROL_IDS().contains("clip-edit-small-part-own-effect");
        // Repeat-hunt probe: Match never shortens a fractional
        // take, and a piece on a 150% row previews/bakes/exports
        // at the length it plays (row speed in the audio).
        Project rp=new Project(); rp.setBpm(120.0); VocalGridRows.INSTANCE.ensure(rp);
        VocalClip rc=new VocalClip("repeat.wav",0,VocalPreset.CLEAN);
        float[] repeatTake=new float[(int)(4.05*48000)];
        for(int i=0;i<repeatTake.length;i++) repeatTake[i]=(float)(Math.sin(2*Math.PI*220*i/48000.0)*0.4);
        VocalGridRows.INSTANCE.placeRecording(rp,rc,0,0.0,repeatTake.length);
        VocalMusicMatch.INSTANCE.apply(rp,rp.getVocalTracks().get(0),Map.of("repeat.wav",repeatTake));
        Main probeMain=new Main(); probeMain.project=rp;
        rp.getVocalTracks().get(0).setSpeed(1.5);
        float[] pieceFast=probeMain.pieceAudio(rc,repeatTake);
        rp.getVocalTracks().get(0).setSpeed(1.0);
        float[] pieceNormal=probeMain.pieceAudio(rc,repeatTake);
        boolean repeatOk=rc.getDurationSteps()>=32.4 && rc.getDurationSteps()==33.0
            && pieceFast.length<pieceNormal.length*0.75
            && pieceFast.length>pieceNormal.length*0.55;
        // v3.23 your-folders probe: each kind its own folder,
        // recent remembered, plain fallback when a folder is
        // gone, encode/decode roundtrip, and a real song file
        // saved into the chosen Songs folder and loaded back.
        FolderPrefs fp=new FolderPrefs()
            .withChosen(FolderKind.SONG,"/music/My Songs")
            .withChosen(FolderKind.PROJECT,"/music/projects")
            .withChosen(FolderKind.VOCALS,"/music/vox")
            .withChosen(FolderKind.EXPORTS,"/music/out")
            .withRecentFile(FolderKind.SONG,"/music/recent/Last Song.json");
        FolderPrefs fpBack=FolderPrefs.Companion.decode(FolderPrefs.Companion.encode(fp));
        boolean foldersOk=fpBack.getChosen().equals(fp.getChosen())
            && fpBack.getRecentFiles().equals(fp.getRecentFiles())
            && fp.startFolder(FolderKind.VOCALS,"/def/vocals",x->true).equals("/music/vox")
            && fp.startFolder(FolderKind.EXPORTS,"/def/exports",x->false).equals("/def/exports")
            && fp.fellBack(FolderKind.EXPORTS,"/def/exports",x->false)
            && !new FolderPrefs().fellBack(FolderKind.SONG,"/def/songs",x->false)
            && fp.startFolder(FolderKind.SONG,"/def/songs",x->x.equals("/music/recent")).equals("/music/recent");
        try{
            Path tmpDir=Files.createTempDirectory("darktone-folders-selftest");
            Project fpSong=DemoProject.INSTANCE.create(); fpSong.setName("Folder Song");
            Path songFile=tmpDir.resolve(FolderPrefs.Companion.safeFileName(fpSong.getName(),"json"));
            Files.writeString(songFile,ProjectIO.INSTANCE.save(fpSong));
            Project fpLoaded=ProjectIO.INSTANCE.load(Files.readString(songFile));
            foldersOk=foldersOk && fpLoaded.getName().equals("Folder Song")
                && fpLoaded.getPatterns().size()==fpSong.getPatterns().size();
            Files.deleteIfExists(songFile); Files.deleteIfExists(tmpDir);
        }catch(Exception e){ foldersOk=false; }
        // v3.35 Hear Myself Live probe (simulated mic, no device):
        // voice through the row stack, knob tweak heard next block,
        // ring mixes over a grid block, project untouched.
        boolean monitorOk=false; double monitorRms=0;
        try{
            Project lp2=new Project(); lp2.setBpm(140.0); VocalGridRows.INSTANCE.ensure(lp2);
            VocalTrack lt=lp2.getVocalTracks().get(0);
            VocalStack.INSTANCE.ensure(lt);
            VocalStack.INSTANCE.addPreset(lt,VocalPreset.DEMON_GROWL);
            String beforeMon=ProjectIO.INSTANCE.save(lp2);
            LiveMonitorProcessor mon=new LiveMonitorProcessor(48000);
            mon.setEnabled(true);
            LiveMonitorRing ring=new LiveMonitorRing(16384);
            float[] mic=new float[512]; float[] monOut=new float[512*2];
            double monEnergy=0; int monFrames=0;
            for(int blk=0;blk<40;blk++){
                for(int i=0;i<512;i++){ int at=blk*512+i;
                    mic[i]=(float)(0.4*Math.sin(2*Math.PI*180*at/48000.0)
                        +0.15*Math.sin(2*Math.PI*360*at/48000.0)); }
                if(blk==20){ // tweak while listening: next blocks change
                    lt.getEffectLayers().get(0).getParams().setPitchShift(-6.0);
                    lt.getEffectLayers().get(0).getParams().setGrit(0.9f); }
                mon.processBlock(mic,0,512,VocalStack.INSTANCE.effective(lt),
                    140.0,lt.getVolume(),lt.getPan(),0.8f,false,monOut,0);
                ring.write(monOut,0,512);
                float[] gridBlock=new float[512*2];
                for(int i=0;i<512;i++){ gridBlock[i*2]=0.1f; gridBlock[i*2+1]=0.1f; }
                int supplied=ring.mixInto(gridBlock,0,512,1f);
                if(blk>=10){ for(float v:gridBlock) monEnergy+=(double)v*v;
                    monFrames+=supplied; }
            }
            monitorRms=Math.sqrt(monEnergy/Math.max(1,monFrames*2));
            monitorOk=monitorRms>0.05 && monFrames==30*512
                && LiveMonitor.INSTANCE.blockFrames(512)==512
                && LiveMonitor.INSTANCE.blockFrames(99999)==4096
                && LiveMonitor.INSTANCE.approxLatencyMs(512)==32
                && LiveMonitor.LABEL.equals("Hear Myself Live")
                && LiveMonitor.HEADPHONE_WARNING.contains("headphones")
                && ProjectIO.INSTANCE.save(lp2).equals(beforeMon)==false; // tweaks are hers, saved as settings
            // Pattern notes themselves never moved by monitoring:
            monitorOk=monitorOk && lp2.getPatterns().get(0).getChannels().stream()
                .allMatch(c->c.getNotes().isEmpty());
        }catch(Throwable e){ monitorOk=false; }
        // v3.37 repeated grid vocal playback: play, stop
        // mid-vocal, play again in the same session must be
        // sample-identical to the first play (state leak
        // made the second play staticky).
        boolean voiceRepeatOk=false;
        try{
            Project vp2=new Project(); vp2.setBpm(140.0);
            VocalGridRows.INSTANCE.ensure(vp2);
            VocalTrack vt=vp2.getVocalTracks().get(0);
            VocalStack.INSTANCE.ensure(vt);
            VocalStack.INSTANCE.addPreset(vt,VocalPreset.DEMON_GROWL);
            float[] vraw=new float[48000*2];
            for(int i=0;i<vraw.length;i++)
                vraw[i]=(float)(0.4*Math.sin(2*Math.PI*180*i/48000.0)
                    +0.15*Math.sin(2*Math.PI*360*i/48000.0));
            VocalClip vc2=new VocalClip("v.wav",0,VocalPreset.CLEAN);
            vc2.setDurationSteps(16.0);
            VocalGridRows.INSTANCE.moveBlock(vp2,vc2,0,0.0);
            vp2.getVocalClips().add(vc2);
            RenderSession vs=new RenderSession(vp2,Map.of("v.wav",vraw),
                Map.of(),Map.of());
            vs.setMode(PlayMode.PATTERN); vs.setPatternVocals(true);
            vs.seekStep(0.0);
            float[] first=new float[94*1024*2];
            for(int b=0;b<94;b++) System.arraycopy(
                vs.renderBlock(1024),0,first,b*2048,2048);
            vs.stopAllNotes(); vs.stopVocalPlaybacks(); vs.seekStep(0.0);
            float[] second=new float[94*1024*2];
            for(int b=0;b<94;b++) System.arraycopy(
                vs.renderBlock(1024),0,second,b*2048,2048);
            voiceRepeatOk=java.util.Arrays.equals(first,second);
        }catch(Throwable e){ voiceRepeatOk=false; }
        // v3.31 DJ Decks probe: load this song + a tone, play,
        // scratch, crossfade, record-separation (deck block is
        // decks only), project untouched.
        boolean djOk=false; double djRms=0;
        try{
            String before=ProjectIO.INSTANCE.save(p);
            DjMixer dj=new DjMixer();
            DjTrack songTrack=DjTracks.INSTANCE.fromSong(p,Map.of(),Map.of(),Map.of(),Map.of(),DjSourceKind.CURRENT_SONG);
            float[] djTone=new float[48000*4];
            for(int i=0;i<48000*2;i++){ float v=(float)(0.5*Math.sin(2*Math.PI*220*i/48000.0));
                djTone[i*2]=v; djTone[i*2+1]=v; }
            dj.getDeckA().load(songTrack);
            dj.getDeckB().load(DjTracks.INSTANCE.fromStereo("tone",djTone,DjSourceKind.EXPORT,false));
            dj.getDeckA().play(); dj.getDeckB().play();
            float[] deckBlock=dj.renderDeckBlock(24000);
            djRms=DjMixer.Companion.rms(deckBlock);
            dj.getDeckA().setScratchVelocity(-2.0);
            float[] scratchBlock=dj.renderDeckBlock(12000);
            dj.getDeckA().setScratchVelocity(null);
            dj.setCrossfader(1f);
            float[] xfBlock=dj.renderBlock(12000);
            dj.stopBoth();
            boolean silentRefused=false;
            try{ DjTracks.INSTANCE.fromStereo("silent",new float[9600],DjSourceKind.EXPORT,false); }
            catch(IllegalArgumentException e){ silentRefused=e.getMessage().contains("silent"); }
            djOk=djRms>0.01&&DjMixer.Companion.rms(scratchBlock)>0.001
                &&DjMixer.Companion.rms(xfBlock)>0.001&&silentRefused
                &&ProjectIO.INSTANCE.save(p).equals(before)
                &&DjMixer.Companion.getCONTROLS().size()>=50
                &&TAB_NAMES.length==12&&TAB_NAMES[TAB_DJ].equals("DJ Decks");
        }catch(Throwable e){ djOk=false; }
        // v3.36 live synth keys: hammer 24 streamed keys at
        // once, every one sounds, none dropped, clean peak.
        boolean synthVoiceOk=false; double synthVoicePeak=0; int synthVoiceKeys=0;
        try{
            Project svp=new Project(); svp.setBpm(200.0); VocalGridRows.INSTANCE.ensure(svp);
            RenderSession svs=new RenderSession(svp,Map.of(),Map.of(),Map.of());
            svs.setLivePlayback(true);
            LayeredSynth terror=DesktopSynth.INSTANCE.layeredPresets().stream()
                .filter(l->l.getName().equals("Terror Stack")).findFirst().orElse(null);
            java.util.List<Long> svIds=new ArrayList<>();
            for(int i=0;i<24;i++) svIds.add(svs.queueLiveSynthVoice(
                terror.getLayers().get(0).getPatch(),terror,36+i*2,0.95f,200.0));
            synthVoiceKeys=svs.liveSynthKeyCount();
            for(int b=0;b<100;b++){
                if(b==60) for(long id:svIds) svs.releaseLiveSynthBuffer(id);
                float[] blk=svs.renderBlock(1024);
                for(float f:blk) synthVoicePeak=Math.max(synthVoicePeak,Math.abs(f));
            }
            synthVoiceOk=synthVoiceKeys==24&&synthVoicePeak>0.05&&synthVoicePeak<=0.999;
        }catch(Throwable e){ synthVoiceOk=false; }
        // v3.38 synth Key Height toggle: Full unchanged, 2/3 is
        // two thirds of Full (never so short the note letters
        // stop fitting), and the saved setting round-trips
        // through the existing settings-file line, default Full.
        boolean keyHeightOk =
            synthKeyHeightFor(190,false)==190
            && synthKeyHeightFor(190,true)==127
            && synthKeyHeightFor(360,true)==240
            && synthKeyHeightFor(100,true)==67
            && synthKeyHeightFor(100,true)>=60
            && synthKeyHeightFor(175,true)<175
            && !parseSynthKeyHeight("")
            && !parseSynthKeyHeight("darktone-folders v1\n")
            && parseSynthKeyHeight(synthKeyHeightSettingLine(true))
            && !parseSynthKeyHeight(synthKeyHeightSettingLine(false))
            && synthKeyHeightLabel(false).equals("Key Height: Full")
            && synthKeyHeightLabel(true).equals("Key Height: 2/3");
        // v3.39 plain voice + music: repeat identical, live =
        // export, clean peak (deterministic quality/gain).
        boolean musicVocalsOk=false;
        try{
            Project mvp=new Project(); mvp.setBpm(150.0);
            VocalGridRows.INSTANCE.ensure(mvp);
            for(Channel ch:mvp.getPatterns().get(0).getChannels()){
                ch.getNotes().clear();
                for(int mvst=0;mvst<16;mvst+=2) ch.getNotes().add(new NoteEvent(mvst,1.0,44+mvst,0.95f));
            }
            float[] vraw=new float[144000];
            for(int i=0;i<vraw.length;i++){ double tt=i/48000.0;
                vraw[i]=(float)(0.55*Math.sin(2*Math.PI*180*tt)+0.22*Math.sin(2*Math.PI*360*tt)); }
            VocalClip mvclip=new VocalClip("v.wav",0,VocalPreset.CLEAN);
            mvclip.setDurationSteps(16.0);
            VocalGridRows.INSTANCE.moveBlock(mvp,mvclip,0,0.0);
            mvp.getVocalClips().add(mvclip);
            RenderSession mvs=new RenderSession(mvp,Map.of("v.wav",vraw),Map.of(),Map.of());
            mvs.setMode(PlayMode.PATTERN); mvs.setPatternVocals(true); mvs.setLivePlayback(true);
            mvs.seekStep(0.0);
            float[] mv1=new float[160*2048]; double mvPeak=0;
            for(int b=0;b<160;b++){ float[] blk=mvs.renderBlock(1024);
                System.arraycopy(blk,0,mv1,b*2048,2048);
                for(float f:blk) mvPeak=Math.max(mvPeak,Math.abs(f)); }
            mvs.stopAllNotes(); mvs.stopVocalPlaybacks(); mvs.seekStep(0.0);
            boolean mvRepeat=true;
            for(int b=0;b<160;b++){ float[] blk=mvs.renderBlock(1024);
                for(int i=0;i<2048;i++) if(blk[i]!=mv1[b*2048+i]) mvRepeat=false; }
            RenderSession mve=new RenderSession(mvp,Map.of("v.wav",vraw),Map.of(),Map.of());
            mve.setMode(PlayMode.PATTERN); mve.setPatternVocals(true); mve.seekStep(0.0);
            boolean mvExport=true;
            for(int b=0;b<160;b++){ float[] blk=mve.renderBlock(1024);
                for(int i=0;i<2048;i++) if(blk[i]!=mv1[b*2048+i]) mvExport=false; }
            musicVocalsOk=mvRepeat&&mvExport&&mvPeak>0.05&&mvPeak<=0.999;
        }catch(Throwable e){ musicVocalsOk=false; }
        System.out.println("SELFTEST version="+VERSION+" synthSounds="+SynthPresets.INSTANCE.getALL().size()
          +" synthPeak="+synthPeak+" fiveMinSteps120_140_200_300="
          +GridLength.INSTANCE.fiveMinuteSteps(120)+"/"+GridLength.INSTANCE.fiveMinuteSteps(140)
          +"/"+GridLength.INSTANCE.fiveMinuteSteps(200)+"/"+GridLength.INSTANCE.fiveMinuteSteps(300)
          +" instruments="+InstrumentId.values().length
          +" vocalPresets="+VocalPreset.values().length+" loops="+Loops.INSTANCE.library().size()
          +" renderSamples="+audio.length+" peak="+peak+" roundtripPatterns="+p2.getPatterns().size()
          +" gridWidths16_32_64="+GridLength.INSTANCE.widthUnits(16,GRID_CELL_W)+"/"
          +GridLength.INSTANCE.widthUnits(32,GRID_CELL_W)+"/"+GridLength.INSTANCE.widthUnits(64,GRID_CELL_W)
          +" midiBytes="+MidiExport.INSTANCE.exportPattern(p,0).length+" tabs="+TAB_NAMES.length
          + " rowsProbe=70 rowsRoundtrip="+rowsRoundtrip+" rowsPeak="+manyPeak+" rowsMidiTracks="+manyMidiTracks
          +" vocalRows="+vocalRowsProbe+" vocalBlockStep=32 vocalStemPeak="+vocalPeak
          +" selectionPasteClips="+selectionPasteProbe
          +" panelControls="+panelControls+" panelParamFields="+panelParamFields
          +" dragOk="+dragOk+" liveDiff="+liveDiff+" bypassPeak="+bypassPeak
          +" morph="+morphProbe.getName()+" mutate="+mutateProbe.getName()
          +" loopOk="+loopOk+" loopPlayhead="+loopPlayhead
          +" heldOk="+heldOk+" heldLateRms="+heldLate+" heldBendEvents="+bendEvents
          +" guardOk="+guardOk+" undoProbeSnaps="+undoProbe.size()
          +" stackOk="+stackOk+" stackOrder="+stackOrder
          +" stackPeak="+stackPeak+" bakedTwicePeak="+twicePeak
          +" repeatOk="+repeatOk+" foldersOk="+foldersOk+" pitcherOk="+pitcherOk+" matchOk="+matchOk+" clipEditOk="+editOk
          +" matchKey="+mr.getAnalysis().getKeyName()
          +" djOk="+djOk+" djRms="+djRms+" monitorOk="+monitorOk+" monitorRms="+monitorRms
          +" synthVoiceOk="+synthVoiceOk+" synthVoiceKeys="+synthVoiceKeys+" synthVoicePeak="+synthVoicePeak
          +" voiceRepeatOk="+voiceRepeatOk+" keyHeightOk="+keyHeightOk+" musicVocalsOk="+musicVocalsOk);
        if (GridLength.INSTANCE.widthUnits(16,GRID_CELL_W)!=64*GRID_CELL_W || GridLength.INSTANCE.widthUnits(32,GRID_CELL_W)!=64*GRID_CELL_W || GridLength.INSTANCE.columnsShown(16)!=64 || GridLength.INSTANCE.columnsShown(256)!=256 || !GridLength.INSTANCE.isFull(128) || peak<=0.01 || p2.getPatterns().isEmpty() || InstrumentId.values().length!=109 || VocalPreset.values().length!=57
          || SynthPresets.INSTANCE.getALL().size()<250 || synthPeak<=0.01
          || GridLength.INSTANCE.fiveMinuteSteps(120)!=2400
          || GridLength.INSTANCE.fiveMinuteSteps(140)!=2800
          || GridLength.INSTANCE.fiveMinuteSteps(200)!=4000
          || GridLength.INSTANCE.fiveMinuteSteps(300)!=6000
          || rowsRoundtrip!=70 || manyPeak<=0.01 || manyMidiTracks!=71
          || vocalRowsProbe!=3 || vocalPeak<=0.01 || selectionPasteProbe!=2
          || panelControls<70 || panelParamFields<30 || !dragOk
          || liveDiff<=0.005 || bypassPeak<=0.01 || !loopOk || !heldOk || !guardOk
          || !stackOk || !repeatOk || !foldersOk || !pitcherOk || !matchOk || !editOk || !djOk || !monitorOk || !synthVoiceOk || !voiceRepeatOk || !keyHeightOk || !musicVocalsOk) System.exit(1);
        System.out.println("SELFTEST_OK");
    }
    /** Deterministic Pattern-tab picture: demo song, 3 vocal rows with
     *  blocks, chorus highlighted. Only for --screenshot. */
    void seedScreenshot(){
        project = DemoProject.INSTANCE.create();
        VocalGridRows.INSTANCE.ensure(project);
        String[] names={"Lead Vocal","Harmony","Ad-libs"};
        for(int i=0;i<3;i++) project.getVocalTracks().get(i).setName(names[i]);
        Object[][] blocks={{"Chorus lead.wav",0,8.0,8.0},{"Chorus harmony.wav",1,8.0,8.0},
            {"Verse lead.wav",0,0.0,8.0},{"Ad-lib.wav",2,20.0,8.0}};
        for(Object[] b:blocks){
            VocalClip c=new VocalClip((String)b[0],0,VocalPreset.CLASSIC_HELLEKTRO);
            c.setDurationSteps((Double)b[3]); project.getVocalClips().add(c);
            VocalGridRows.INSTANCE.moveBlock(project,c,(Integer)b[1],(Double)b[2]);
            if(selVocalClip==null) selVocalClip=c;
        }
        int musicRows=project.getPatterns().get(0).getChannels().size();
        selection=new GridSelectionRect(0,musicRows,8,15);
        selectMode=true; vocalRowSelected=true; selTrack=0; selStep=8;
        vocalPanelOpen=true; vocalPanelRow=0;
        LoopRegion.INSTANCE.setFromUiNumbers(project,9,16);
        // Held Tone demo block (v2.4.4): witch house drone held
        // across the loop region, panel open under the grid.
        int padRow=7;
        project.getPatterns().get(0).getChannels().get(padRow).getNotes()
            .removeIf(n->Math.round(n.getStartStep())>=8&&Math.round(n.getStartStep())<16);
        NoteEvent heldDemo=new NoteEvent(8.0,8.0,45,0.9f);
        heldDemo.setHeldTone(HeldTone.INSTANCE.preset("Witch House Drone").getSpec());
        project.getPatterns().get(0).getChannels().get(padRow).getNotes().add(heldDemo);
        heldRow=padRow; heldNote=heldDemo; heldPanelOpen=true; selRow=padRow; selStep=8;
    }
    Pattern pattern(){ selPattern=Math.max(0,Math.min(selPattern,project.getPatterns().size()-1)); return project.getPatterns().get(selPattern); }
    int wholeSongSteps(){ int furthest=0; for(Channel c:pattern().getChannels()) for(NoteEvent n:c.getNotes()) furthest=Math.max(furthest,(int)n.getStartStep());
        int vocalEnd=0; for(VocalClip v:project.getVocalClips()) vocalEnd=Math.max(vocalEnd,(int)Math.ceil(v.endStep(project.getStepsPerBar())));
        return GridLength.INSTANCE.wholeSongSteps(Math.max(project.songLengthBars()*project.getStepsPerBar(),vocalEnd),furthest,project.getBpm()); }
    Channel channel(){ Pattern p=pattern(); selRow=Math.max(0,Math.min(selRow,p.getChannels().size()-1)); return p.getChannels().get(selRow); }
    VocalTrack track(){ VocalGridRows.INSTANCE.ensure(project); selTrack=Math.max(0,Math.min(selTrack,project.getVocalTracks().size()-1)); return project.getVocalTracks().get(selTrack); }
    Path homeDir(){ return Paths.get(System.getProperty("user.home"),"DarkToneDAWLite"); }
    void newSession(){ withAudioLock(()->{ session = new RenderSession(project, vocalAudio, clipAudio, sampleAudio); session.setPatternIndex(selPattern);
        // v2.4.6 resource guard: this is the realtime player, so
        // long synth Held Tones render beside playback and the
        // voice cap sheds under CPU pressure. Exports use their
        // own exact offline sessions.
        session.setLivePlayback(true);
        // Dense-playback guard: start live playback at a gentler
        // voice cap so the first dense chorus does not chop
        // before the CPU shedding reacts; it climbs back to the
        // full cap on its own when there is headroom. Exports
        // use fresh sessions at the full cap, unchanged.
        session.setVoiceCap(32); }); }
    void status(String s){ SwingUtilities.invokeLater(()->status.setText(s)); }
    // Undo snapshots are whole-project copies: capped by count
    // AND total size (v2.4.6), so a complex long song cannot
    // pile up hundreds of MB of snapshots over a session. The
    // newest edits always stay undoable.
    void pushUndo(){ try{ undoStack.push(ProjectIO.INSTANCE.save(project)); UndoGuard.trim(undoStack); redoStack.clear(); }catch(Exception ignored){} }
    // Autosave (v2.4.6): bursts of tweaks (slider drags fire per
    // tick) coalesce into one save after a short quiet moment,
    // written off the UI thread — serialising a complex long
    // song on every tick froze the app. The write itself stays
    // crash-safe (temp + prev + atomic move). Closing the
    // window flushes immediately, so work is never left unsaved.
    final javax.swing.Timer autosaveTimer = new javax.swing.Timer(400, e->queueAutosave());
    final java.util.concurrent.ExecutorService autosaveWorker =
        java.util.concurrent.Executors.newSingleThreadExecutor(r->{ Thread t=new Thread(r,"autosave"); t.setDaemon(true); return t; });
    volatile boolean autosaveQueued = false;
    void autosave(){ autosaveTimer.setRepeats(false); autosaveTimer.restart(); }
    void queueAutosave(){ if(autosaveQueued) return; autosaveQueued=true;
        autosaveWorker.submit(()->{ autosaveQueued=false; autosaveNow(); }); }
    void flushAutosave(){ autosaveTimer.stop(); autosaveNow(); }
    void autosaveNow(){ try{ Files.createDirectories(homeDir());
            // Crash-safe (Dec 17 2026): write to a temp file, keep the
            // previous autosave as autosave-prev.json, then move into
            // place — a crash mid-write can never corrupt the only copy
            // of somebody's song, and restore falls back to the prev.
            Path dir=homeDir(), tmp=dir.resolve("autosave.tmp.json");
            Files.writeString(tmp, ProjectIO.INSTANCE.save(project));
            Path cur=dir.resolve("autosave.json");
            if(Files.exists(cur)) Files.copy(cur, dir.resolve("autosave-prev.json"), StandardCopyOption.REPLACE_EXISTING);
            try{ Files.move(tmp, cur, StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING); }
            catch(Exception atomicUnsupported){ Files.move(tmp, cur, StandardCopyOption.REPLACE_EXISTING); } }
        catch(Throwable ignored){ /* Autosave must never crash the app — Throwable, so an OutOfMemoryError cannot kill it. */ } }
    void changed(){ autosave(); refreshAll(); }
    void loadSavedAudio(){
        for (String sub : new String[]{"vocals","clips","samples"}) {
          // Vocals may live in your chosen Vocals folder (v3.23)
          // or a recent one — look in all of them, newest last so
          // the newest copy of a take wins. Old takes in the
          // default folder are never lost.
          java.util.List<Path> dirs=new ArrayList<>();
          dirs.add(homeDir().resolve(sub));
          if(sub.equals("vocals")){
              java.util.List<String> recent=folderPrefs.getRecentFolders()
                  .getOrDefault(FolderKind.VOCALS,List.of());
              for(int i=recent.size()-1;i>=0;i--) dirs.add(Paths.get(recent.get(i)));
              String chosen=folderPrefs.chosenFolder(FolderKind.VOCALS);
              if(chosen!=null) dirs.add(Paths.get(chosen));
          }
          for(Path dir : dirs) {
            if(!Files.isDirectory(dir)) continue;
            try (var stream = Files.list(dir)) { stream.filter(f->f.toString().toLowerCase().endsWith(".wav")).forEach(f->{
                try{ byte[] b=Files.readAllBytes(f); String n=f.getFileName().toString();
                    if(sub.equals("vocals")) vocalAudio.put(n, AudioTools.INSTANCE.decodeWavToMono48k(b));
                    else if(sub.equals("clips")) clipAudio.put(n, AudioTools.INSTANCE.decodeWavToStereo48k(b));
                    else sampleAudio.put(n, AudioTools.INSTANCE.decodeWavToStereo48k(b));
                }catch(Exception ignored){}
            }); } catch(Exception ignored){}
          }
        }
    }
    void build() {
        loadFolderPrefs();
        loadSavedAudio();
        if(!screenshotMode) for(String name:new String[]{"autosave.json","autosave-prev.json"}) try{ Path auto=homeDir().resolve(name);
            if(Files.exists(auto)){ Project p=ProjectIO.INSTANCE.load(Files.readString(auto));
                if(!p.getPatterns().isEmpty()){ project=p; break; } }
        }catch(Throwable ignored){ /* corrupt autosave: fall back to prev, never crash on start */ }
        VocalGridRows.INSTANCE.ensure(project);
        newSession();
        for(int i=0;i<WHITE.length();i++) keyMap.put(WHITE.charAt(i), WHITE_OFF[i]);
        for(int i=0;i<BLACK.length();i++) if(BLACK_OFF[i]>=0) keyMap.put(BLACK.charAt(i), BLACK_OFF[i]);
        for(BeatboxKind k:BeatboxKind.values()) beatboxRows.put(k,k.getInstrument());
        frame = new JFrame("StaticBlack DAW "+VERSION+" — Free DAW for PC and Linux");
        frame.setDefaultCloseOperation(JFrame.EXIT_ON_CLOSE);
        frame.addWindowListener(new WindowAdapter(){
            public void windowClosing(WindowEvent e){ flushAutosave(); } });
        frame.setSize(1440,900);
        JPanel root = new JPanel(new BorderLayout()); root.setBackground(bg);
        root.add(transport(), BorderLayout.NORTH);
        tabs = new JTabbedPane(); tabs.setFont(new Font("SansSerif",Font.BOLD,16));
        for(String t:TAB_NAMES) tabs.addTab(t, new JPanel());
        tabs.addChangeListener(e->{ if(!refreshing){
            // Landing on the Synth tab means the computer keyboard
            // plays the synth (the Keys | Synth switch in step 2
            // can still flip it back) — no silent keys surprise.
            if(tabs.getSelectedIndex()==TAB_SYNTH) synthTarget=true;
            refreshAll(); } });
        root.add(tabs, BorderLayout.CENTER);
        JPanel south = new JPanel(new BorderLayout()); south.setBackground(panel);
        status.setForeground(fg); status.setFont(new Font("SansSerif",Font.PLAIN,14));
        south.add(status, BorderLayout.CENTER);
        JPanel donate = new JPanel(new FlowLayout(FlowLayout.RIGHT)); donate.setBackground(panel);
        donate.add(btn("Donate: Cash App $Zoeflapjacks", e->about()));
        JLabel fb=new JLabel("Contact: zoeflapjacks@gmail.com"); fb.setForeground(fg); donate.add(fb);
        south.add(donate, BorderLayout.EAST);
        root.add(south, BorderLayout.SOUTH);
        frame.setContentPane(root);
        frame.setJMenuBar(menuBar());
        installKeys();
        // Playhead repaint (grid-glitch family check, Dec 20):
        // the grid playhead only moved when something else
        // repainted, so it froze then jumped. Repaint just the
        // grid panel on a timer while the song lane plays —
        // never rebuild the tab (that is what flickers).
        new javax.swing.Timer(100,e->{
            if(transportPlaying&&tabs!=null
                &&tabs.getSelectedIndex()==TAB_PATTERN
                &&patternGridPanel!=null) patternGridPanel.repaint();
        }).start();
        // Resizing the window re-fits the keyboard (Synth/Keys
        // tabs) so the keys are never cropped at a smaller
        // window size; debounced so dragging does not flicker.
        javax.swing.Timer resizeTimer=new javax.swing.Timer(300,e->{
            if(tabs!=null&&(tabs.getSelectedIndex()==TAB_SYNTH
                ||tabs.getSelectedIndex()==TAB_KEYS)) refreshAll();
        });
        resizeTimer.setRepeats(false);
        frame.addComponentListener(new ComponentAdapter(){
            public void componentResized(ComponentEvent e){ resizeTimer.restart(); }
        });
        refreshAll();
        frame.setVisible(true);
    }
    // ---------- small helpers ----------
    JButton btn(String t, ActionListener a){ JButton b=new JButton(t); b.addActionListener(a); b.setFocusable(false);
        b.setFont(new Font("SansSerif",Font.BOLD,14)); b.setMargin(new Insets(6,10,6,10)); return b; }
    JToggleButton tog(String t, boolean on, Consumer<Boolean> c){ JToggleButton b=new JToggleButton(t,on); b.setFocusable(false);
        b.setFont(new Font("SansSerif",Font.BOLD,14)); b.addActionListener(e->c.accept(b.isSelected())); return b; }
    JButton smallBtn(String t, ActionListener a){ JButton b=btn(t,a);
        b.setFont(new Font("SansSerif",Font.BOLD,12)); b.setMargin(new Insets(2,4,2,4)); return b; }
    JButton bigBtn(String t, ActionListener a){ JButton b=btn(t,a);
        b.setFont(new Font("SansSerif",Font.BOLD,20)); b.setMargin(new Insets(14,28,14,28)); return b; }
    /** Vocal Music Match (v3.25): one big button, sync/tone/pitch
     *  to the music. Non-destructive — ordinary settings only,
     *  everything still adjustable after, Undo brings it back. */
    JPanel vocalMusicMatchPanel(VocalTrack t){
        JPanel box=section("Vocal Music Match — "+t.getName());
        box.add(lab("One press: this vocal row syncs to the grid and tempo, pitch correction"));
        box.add(lab("snaps to the music's key, and tone / space / level blend to sit with the music."));
        box.add(lab("Nothing is baked — every vocal setting stays adjustable after, and Undo brings it all back."));
        box.add(flow(bigBtn("Vocal Music Match",e->{
            pushUndo();
            VocalMusicMatch.Result r=VocalMusicMatch.INSTANCE.apply(project,t,vocalAudio);
            changed(); status(r.getMessage());
        }), btn("↩ Undo",e->undo())));
        return box;
    }

    // ---------- voice clip editing (v3.26) ----------
    /** Fill in block lengths from loaded audio so part edits know
     *  where each block ends. Sound does not change. */
    void ensureClipDurations(VocalTrack t){
        for(VocalClip c:project.getVocalClips()){
            if(c.getTrackId()!=t.getId()) continue;
            float[] a=vocalAudio.get(c.getFileName());
            if(a!=null) VocalGridRows.INSTANCE.ensureDuration(c,a.length,project.getBpm(),t.getSpeed());
        }
    }
    /** Run one clip edit: undo snapshot first, plain result after.
     *  A refused edit changes nothing and pushes no undo. */
    void clipEditAction(VocalTrack t, java.util.function.Supplier<VocalClipEdit.Result> op, Runnable after){
        String snap=ProjectIO.INSTANCE.save(project);
        ensureClipDurations(t);
        VocalClipEdit.Result r;
        synchronized(audioLock){ r=op.get(); }
        if(r.getOk()){
            pushUndoSnapshot(snap);
            if(r.getClip()!=null) selVocalClip=r.getClip();
            // Row edits replace pieces with copies: never keep a
            // chosen block that is no longer in the song (a later
            // Bake/Add would otherwise act on the deleted piece).
            if(selVocalClip!=null&&!project.getVocalClips().contains(selVocalClip))
                selVocalClip=null;
            if(r.getClipboard()!=null) clipClipboard=r.getClipboard();
            selTrack=project.getVocalTracks().indexOf(t); vocalRowSelected=true;
            after.run();
        }
        status(r.getMessage());
    }
    int clipRowIndex(VocalTrack t){ return project.getVocalTracks().indexOf(t); }
    /**
     * Voice clip editing, big and plain, same panel on the Vocals
     * tab and in the grid vocal panel: pick a part by square
     * numbers (or the chosen block / highlight / chosen square /
     * playhead), then cut it, copy just that part, paste it
     * insert / overwrite / overlay, take it out leaving or
     * closing the gap, or edit that small part only with its own
     * effect. Nothing is destructive; Undo undoes every edit.
     */
    JPanel vocalClipEditPanel(VocalTrack t,Runnable after){
        JPanel box=section("✂ Voice clip editing — "+t.getName()
            +" (cut, copy a part, paste, take out, edit a small part)");
        box.add(lab("Pick a part of the voice by square numbers (the numbers at the top of the grid),"));
        box.add(lab("then press one big button. The recording itself is never cut — every piece just"));
        box.add(lab("plays its own part of it, with its own volume and fades. Undo undoes every edit."));
        box.add(flow(lab("Part from square:"),spinnerStep(clipPartFrom,v->clipPartFrom=v),
            lab("to square:"),spinnerStep(clipPartTo,v->clipPartTo=v),
            lab("Paste at square:"),spinnerStep(clipPasteAt,v->clipPasteAt=v),
            lab(clipClipboard==null?"Nothing copied yet."
                :"Copied: "+clipClipboard.describe()+".")));
        box.add(flow(
            btn("Part = Chosen Block",e->{
                if(selVocalClip==null||selVocalClip.getTrackId()!=t.getId()
                        ||!project.getVocalClips().contains(selVocalClip)){
                    status("Click a vocal block on the grid first, then Part = Chosen Block."); return; }
                ensureClipDurations(t);
                double start=selVocalClip.startStep(project.getStepsPerBar());
                clipPartFrom=(int)Math.floor(start)+1;
                clipPartTo=Math.max(clipPartFrom,(int)Math.ceil(start+vocalBlockDuration(selVocalClip)));
                after.run(); status("Part is squares "+clipPartFrom+" to "+clipPartTo
                    +" ("+selVocalClip.getFileName().replace(".wav","")+").");}),
            btn("Part = Highlight",e->{
                if(selection==null){ status("Highlight some squares on the grid first (Select blocks ON + drag), then Part = Highlight."); return; }
                clipPartFrom=selection.getStepStart()+1;
                clipPartTo=selection.getStepStart()+selection.getStepCount();
                after.run(); status("Part is the highlighted squares "+clipPartFrom+" to "+clipPartTo+".");}),
            btn("From = Chosen Square ("+(selStep+1)+")",e->{clipPartFrom=selStep+1; after.run();}),
            btn("To = Chosen Square ("+(selStep+1)+")",e->{clipPartTo=selStep+1; after.run();}),
            btn("Paste At = Chosen Square ("+(selStep+1)+")",e->{clipPasteAt=selStep+1; after.run();}),
            btn("Paste At = Playhead",e->{
                clipPasteAt=Math.max(1,(int)Math.floor(session.getPlayheadStep())+1);
                after.run(); status("Paste square is the playhead: square "+clipPasteAt+".");})));
        double from=clipPartFrom-1, to=clipPartTo, at=clipPasteAt-1;
        box.add(flow(
            bigBtn("✂ Split Block At Chosen Square",e->{
                if(!needVocalBlock()) return;
                clipEditAction(t,()->VocalClipEdit.INSTANCE.splitAt(project,selVocalClip,selStep),after);}),
            bigBtn("✂ Split At Playhead",e->{
                if(!needVocalBlock()) return;
                double playhead=Math.floor(session.getPlayheadStep());
                clipEditAction(t,()->VocalClipEdit.INSTANCE.splitAt(project,selVocalClip,playhead),after);}),
            btn("↩ Undo",e->undo())));
        box.add(flow(
            btn("Trim Start +1 Step",e->trimBlockAction(1,0)),
            btn("Trim Start −1 Step (bring voice back)",e->trimBlockAction(-1,0)),
            btn("Trim End +1 Step Longer (bring voice back)",e->trimBlockAction(0,1)),
            btn("Trim End −1 Step Shorter",e->trimBlockAction(0,-1)),
            btn("Crop Block To This Part",e->{
                if(!needVocalBlock()) return;
                clipEditAction(t,()->VocalClipEdit.INSTANCE.cropTo(project,selVocalClip,from,to),after);})));
        box.add(flow(
            bigBtn("⧉ Copy This Part",e->
                clipEditAction(t,()->VocalClipEdit.INSTANCE.copyPart(project,clipRowIndex(t),from,to),after)),
            bigBtn("Paste Insert — Push Later Voice",e->
                clipEditAction(t,()->VocalClipEdit.INSTANCE.pasteInsert(project,clipRowIndex(t),clipClipboard,at),after))));
        box.add(flow(
            bigBtn("Paste Overwrite — Replace Underneath",e->
                clipEditAction(t,()->VocalClipEdit.INSTANCE.pasteOverwrite(project,clipRowIndex(t),clipClipboard,at,clipCrossfade),after)),
            bigBtn("Paste Overlay — Hear Both Voices",e->
                clipEditAction(t,()->VocalClipEdit.INSTANCE.pasteOverlay(project,clipRowIndex(t),clipClipboard,at,clipCrossfade),after))));
        box.add(flow(
            bigBtn("Take Out This Part — Leave A Gap",e->
                clipEditAction(t,()->VocalClipEdit.INSTANCE.deletePart(project,clipRowIndex(t),from,to,false),after)),
            bigBtn("Take Out — Close The Gap",e->
                clipEditAction(t,()->VocalClipEdit.INSTANCE.deletePart(project,clipRowIndex(t),from,to,true),after))));
        box.add(flow(
            bigBtn("Edit This Small Part Only — Own Effect",e->
                clipEditAction(t,()->VocalClipEdit.INSTANCE.isolatePart(project,clipRowIndex(t),from,to),after)),
            lab("That part becomes its own piece with its own preset / Voice Pitcher / pitch below.")));
        box.add(sliderRow("Crossfade edges (steps)",0,4,clipCrossfade,
            v->clipCrossfade=v));
        // The chosen piece itself: own volume/pan/fades, own effect.
        VocalClip piece=(selVocalClip!=null&&selVocalClip.getTrackId()==t.getId()
            &&project.getVocalClips().contains(selVocalClip))?selVocalClip:null;
        if(piece==null){
            box.add(lab("No piece chosen yet — click a vocal block, or Edit This Small Part Only above."));
            return box;
        }
        double pStart=piece.startStep(project.getStepsPerBar());
        box.add(head("Chosen piece: "+piece.getFileName().replace(".wav","")
            +" — squares "+((int)Math.floor(pStart)+1)+" to "
            +((int)Math.ceil(pStart+vocalBlockDuration(piece)))
            +(piece.getOwnEffect()?" — its OWN voice effect":" — follows the row effect")));
        box.add(sliderRow("This piece volume",0,1.5,piece.getVolume(),v->piece.setVolume((float)v)));
        box.add(sliderRow("This piece pan (left–right, adds to row pan)",-1,1,piece.getPan(),
            v->piece.setPan((float)v)));
        box.add(sliderRow("This piece fade in (steps)",0,8,piece.getFadeInSteps(),
            v->piece.setFadeInSteps(v)));
        box.add(sliderRow("This piece fade out (steps)",0,8,piece.getFadeOutSteps(),
            v->piece.setFadeOutSteps(v)));
        box.add(flow(
            btn("Crossfade This Piece's Edges ("+clipCrossfade+" steps)",e->
                clipEditAction(t,()->VocalClipEdit.INSTANCE.crossfadeEdges(piece,clipCrossfade),after)),
            btn("▶ Play This Piece",e->previewClip(piece)),
            btn("✔ Bake This Piece — New Copy, Original Kept",e->saveVocalsThisWay(t))));
        if(!piece.getOwnEffect()){
            box.add(flow(bigBtn("Give This Piece Its Own Effect",e->
                clipEditAction(t,()->{
                    VocalClipEdit.INSTANCE.giveOwnEffect(project,piece,t);
                    return new VocalClipEdit.Result(true,
                        "This piece now has its own voice effect, starting from the row's sound. "
                        +"Change its preset, Voice Pitcher and pitch below — the rest of the row stays as it was.",
                        piece,java.util.List.of(piece),null);
                },after)),
                lab("Starts from the row sound; row changes after this leave this piece alone.")));
            return box;
        }
        java.util.List<VocalEffectLayer> ownLayers=VocalStack.INSTANCE.ensure(piece);
        box.add(lab("This piece's own layers, in order: "
            +VocalStack.INSTANCE.describe(ownLayers)));
        VocalParams q=ownLayers.get(0).getParams();
        box.add(flow(lab("Preset for this piece only:"),
            combo(presetNames(),clipOwnPresetIdx,i->clipOwnPresetIdx=i),
            btn("Use This Preset For This Piece Only",e->{
                pushUndo(); VocalPreset vp=VocalPreset.values()[clipOwnPresetIdx];
                VocalStack.INSTANCE.replaceLayer(piece,0,vp,VocalChain.INSTANCE.paramsFor(vp));
                after.run(); previewClip(piece);
                status(vp.getDisplayName()+" is now this piece's own effect. The rest of "+t.getName()+" is unchanged.");}),
            btn("＋ Add As Layer To This Piece",e->{
                pushUndo(); VocalPreset vp=VocalPreset.values()[clipOwnPresetIdx];
                int layerAt=VocalStack.INSTANCE.addPreset(piece,vp);
                if(layerAt<0){ status("That is "+VocalStack.MAX_LAYERS+" layers on this piece — remove one first."); return; }
                after.run(); previewClip(piece);
                status(vp.getDisplayName()+" added as layer "+(layerAt+1)+" on this piece only.");})));
        JPanel pitcher=flow(lab("Voice Pitcher for this piece only (adds as a layer):"));
        for(VocalPreset vp:VoicePitcher.INSTANCE.getPRESETS())
            pitcher.add(btn("＋ "+VoicePitcher.INSTANCE.shortName(vp),e->{
                pushUndo();
                int layerAt=VocalStack.INSTANCE.addPreset(piece,vp);
                if(layerAt<0){ status("That is "+VocalStack.MAX_LAYERS+" layers on this piece — remove one first."); return; }
                after.run(); previewClip(piece);
                status(vp.getDisplayName()+" added to this piece only. Move its Pitch and Formant below.");}));
        box.add(pitcher);
        box.add(sliderRow("This piece Pitch (semitones)",-12,12,q.getPitchShift(),
            v->{q.setPitchShift(v); autosave();}));
        box.add(sliderRow("This piece Formant",-12,12,q.getFormantShift(),
            v->{q.setFormantShift(v); autosave();}));
        box.add(sliderRow("This piece Breathiness",0,1,q.getBreathiness(),
            v->{q.setBreathiness((float)v); autosave();}));
        box.add(sliderRow("This piece Voice Pitcher Mix (0 = original, 1 = all pitched)",0,1,
            q.getVoicePitcherMix(),v->{q.setVoicePitcherMix((float)v); autosave();}));
        box.add(sliderRow("This piece Pitch Correction strength",0,1,q.getCorrectionStrength(),
            v->{q.setCorrectionStrength((float)v); autosave();}));
        box.add(sliderRow("This piece Tone (dark–bright)",-1,1,q.getToneEq(),
            v->{q.setToneEq((float)v); autosave();}));
        box.add(flow(
            btn("Use Row Effect Again For This Piece",e->
                clipEditAction(t,()->VocalClipEdit.INSTANCE.useRowEffect(piece),after)),
            btn("↩ Undo",e->undo()),
            lab("Every knob here shapes only this piece, heard live while it plays.")));
        return box;
    }
    JToggleButton smallTog(String t, boolean on, Consumer<Boolean> c){ JToggleButton b=tog(t,on,c);
        b.setFont(new Font("SansSerif",Font.BOLD,12)); b.setMargin(new Insets(2,4,2,4)); return b; }
    int musicRowCount(){ return pattern().getChannels().size(); }
    int unifiedSelectedRow(){ return vocalRowSelected?musicRowCount()+selTrack:selRow; }
    JLabel lab(String t){ JLabel l=new JLabel(t); l.setAlignmentX(Component.LEFT_ALIGNMENT); l.setForeground(fg); l.setFont(new Font("SansSerif",Font.PLAIN,14)); return l; }
    JLabel head(String t){ JLabel l=new JLabel(t); l.setAlignmentX(Component.LEFT_ALIGNMENT); l.setForeground(accent); l.setFont(new Font("SansSerif",Font.BOLD,18)); return l; }
    JPanel flow(Component... cs){ JPanel p=new JPanel(new FlowLayout(FlowLayout.LEFT,6,4)); p.setBackground(bg); for(Component c:cs)p.add(c); return p; }
    JPanel vbox(){ JPanel p=new JPanel(); p.setLayout(new BoxLayout(p,BoxLayout.Y_AXIS)); p.setBackground(bg); return p; }
    JPanel section(String title){ JPanel p=vbox(); p.setBorder(new TitledBorder(new LineBorder(accent),title,TitledBorder.LEFT,TitledBorder.TOP,new Font("SansSerif",Font.BOLD,15),accent)); return p; }
    JScrollPane scroll(JPanel p){ JScrollPane s=new JScrollPane(p); s.getVerticalScrollBar().setUnitIncrement(24); s.setBorder(null); return s; }
    JPanel sliderRow(String label,double min,double max,double val,DoubleConsumer c){
        JPanel p=new JPanel(new BorderLayout(6,0)); p.setBackground(bg); p.setMaximumSize(new Dimension(900,34));
        JLabel l=lab(label); l.setPreferredSize(new Dimension(210,26)); p.add(l,BorderLayout.WEST);
        JSlider s=new JSlider(0,1000,(int)Math.round((val-min)/(max-min)*1000)); s.setFocusable(false); s.setBackground(bg);
        JLabel v=lab(String.format("%.2f",val)); v.setPreferredSize(new Dimension(64,26));
        s.addChangeListener(e->{ double x=min+(max-min)*s.getValue()/1000.0; v.setText(String.format("%.2f",x)); c.accept(x); autosave(); });
        p.add(s,BorderLayout.CENTER); p.add(v,BorderLayout.EAST); return p;
    }
    /**
     * Section Loop dialog: input start number and end number
     * (steppers, grid numbering from 1), then Start / Stop /
     * Remove. Simple, plain words. Remove clears both numbers
     * back to whole song in one click; playback keeps going.
     */
    void sectionLoopDialog(){
        JDialog dialog=new JDialog(frame,"🔁 Section Loop",false);
        JPanel root=vbox();
        root.add(head("Section Loop — replay one part over and over"));
        root.add(lab("Type the start step number and the end step number (the numbers at the top of the grid), then press Start. Music and vocals replay between them together."));
        int[] nums={project.getLoopStartStep()+1,project.getLoopEndStep()};
        JPanel numsRow=flow(lab("Start step:"),
            spinnerStep(nums[0],v->nums[0]=v),
            lab("End step:"),
            spinnerStep(nums[1],v->nums[1]=v),
            smallBtn("Start = chosen square ("+(selStep+1)+")",e->{nums[0]=selStep+1; dialog.dispose(); sectionLoopDialogWith(nums);}),
            smallBtn("End = chosen square ("+(selStep+1)+")",e->{nums[1]=selStep+1; dialog.dispose(); sectionLoopDialogWith(nums);}));
        root.add(numsRow);
        root.add(flow(
            btn("▶ Start Loop",e->{
                String msg=LoopRegion.INSTANCE.setFromUiNumbers(project,nums[0],nums[1]);
                if(project.getLoopRegionOn()){
                    autosave(); dialog.dispose(); refreshAll();
                    playPattern(true);
                }
                status(msg);}),
            btn("■ Stop Loop (whole song)",e->{
                project.setLoopRegionOn(false); autosave(); dialog.dispose(); refreshAll();
                status("Section Loop stopped — whole song plays. Numbers kept for next time.");}),
            btn("✕ Remove Loop",e->{
                project.setLoopRegionOn(false);
                project.setLoopStartStep(0); project.setLoopEndStep(16);
                autosave(); dialog.dispose(); refreshAll();
                status("Loop removed — whole song plays. Playback keeps going.");}),
            btn("Close",e->dialog.dispose())));
        root.add(lab(project.getLoopRegionOn()
            ? "Now looping steps "+(project.getLoopStartStep()+1)+" to "+project.getLoopEndStep()+"."
            : "Loop is off — whole song plays."));
        dialog.setContentPane(scroll(root));
        dialog.setSize(760,340); dialog.setLocationRelativeTo(frame); dialog.setVisible(true);
    }
    void sectionLoopDialogWith(int[] nums){
        project.setLoopStartStep(Math.max(0,nums[0]-1));
        project.setLoopEndStep(Math.max(1,nums[1]));
        sectionLoopDialog();
    }
    JSpinner spinnerStep(int value,IntConsumer c){
        JSpinner sp=new JSpinner(new SpinnerNumberModel(Math.max(1,value),1,100000,1));
        sp.setFocusable(false); sp.setFont(new Font("SansSerif",Font.BOLD,16));
        sp.setPreferredSize(new Dimension(84,32));
        sp.addChangeListener(e->{ if(!refreshing) c.accept(((Number)sp.getValue()).intValue()); });
        return sp;
    }
    JComboBox<String> combo(String[] items,int sel,IntConsumer c){ JComboBox<String> b=new JComboBox<>(items);
        b.setSelectedIndex(Math.max(0,Math.min(sel,items.length-1))); b.setFocusable(false); b.setFont(new Font("SansSerif",Font.PLAIN,14));
        b.addActionListener(e->{ if(!refreshing) c.accept(b.getSelectedIndex()); }); return b; }
    String ask(String title,String initial){ String s=JOptionPane.showInputDialog(frame,title,initial); return (s==null||s.isBlank())?null:s.trim(); }
    boolean confirm(String msg){ return JOptionPane.showConfirmDialog(frame,msg,"Are you sure?",JOptionPane.YES_NO_OPTION)==JOptionPane.YES_OPTION; }
    void info(String msg){ JOptionPane.showMessageDialog(frame,msg); }
    JMenuItem item(String t, ActionListener a){ JMenuItem i=new JMenuItem(t); i.addActionListener(a); return i; }
    JMenuBar menuBar(){
        JMenuBar mb=new JMenuBar();
        JMenu file=new JMenu("File");
        file.add(item("Save Project…",e->saveProject())); file.add(item("Open Project…",e->openProject()));
        file.add(item("Load From Other Places (audio / MIDI / sample / vocal / zip)…",e->importAny("any")));
        file.add(item("Export Mix WAV…",e->exportWav())); file.add(item("Export Stems ZIP…",e->exportStems()));
        file.add(item("Export MIDI (song)…",e->exportMidi(true))); file.add(item("Export MIDI (pattern)…",e->exportMidi(false)));
        file.add(item("Your Folders — Songs / Projects / Vocals / Exports…",e->tabs.setSelectedIndex(TAB_PROJECT)));
        file.add(item("Report a problem (email)",e->reportProblem())); mb.add(file);
        JMenu edit=new JMenu("Edit");
        edit.add(item("Undo",e->undo())); edit.add(item("Redo",e->redo()));
        edit.add(item("Beatbox It — mouth beat to blocks",e->{tabs.setSelectedIndex(0); startMic("beatbox");}));
        edit.add(item("Performance Pads",e->performancePads())); mb.add(edit);
        JMenu view=new JMenu("View");
        for(int i=0;i<TAB_NAMES.length;i++){ final int t=i; view.add(item(TAB_NAMES[i],e->tabs.setSelectedIndex(t))); }
        mb.add(view);
        JMenu help=new JMenu("Help");
        help.add(item("Guided Tour",e->guidedTour()));
        help.add(item("Keyboard: A S D F G H J K L ; ' = white keys, Q W E R T Y U I O P = black keys, Z/X octave",e->{}));
        help.add(item("Voice safety — read before screaming",e->voiceSafety()));
        help.add(item("About / Donate",e->about())); mb.add(help);
        return mb;
    }
    void pushUndoSnapshot(String snap){ undoStack.push(snap); UndoGuard.trim(undoStack); redoStack.clear(); }
    void undo(){ if(undoStack.isEmpty()){status("Nothing to undo.");return;} redoStack.push(ProjectIO.INSTANCE.save(project)); UndoGuard.trim(redoStack);
        String snap=undoStack.pop();
        withAudioLock(()->{ project=ProjectIO.INSTANCE.load(snap); VocalGridRows.INSTANCE.ensure(project); selVocalClip=null; newSession(); });
        changed(); status("Undone."); }
    void redo(){ if(redoStack.isEmpty()){status("Nothing to redo.");return;} undoStack.push(ProjectIO.INSTANCE.save(project)); UndoGuard.trim(undoStack);
        String snap=redoStack.pop();
        withAudioLock(()->{ project=ProjectIO.INSTANCE.load(snap); VocalGridRows.INSTANCE.ensure(project); selVocalClip=null; newSession(); });
        changed(); status("Redone."); }
    /** One grouped Record & Play deck, same order everywhere:
     *  Play/Stop, record synth, play synth, record over grid+vocals,
     *  play/record everything together, Stop Vocals (separate). */
    JPanel recordPlayDeck(){
        JPanel p=new JPanel(new FlowLayout(FlowLayout.LEFT,6,4)); p.setBackground(panel);
        p.setBorder(new TitledBorder(new LineBorder(accent),"Record & Play",
            TitledBorder.LEFT,TitledBorder.TOP,new Font("SansSerif",Font.BOLD,14),accent));
        p.add(btn("▶ Play Pattern",e->playPattern(false)));
        p.add(btn("▶ Play Song",e->playSong()));
        p.add(btn("▶ Play Everything Together",e->playEverythingTogether()));
        p.add(btn("■ Stop All",e->stopAll()));
        p.add(btn(synthRecording?"■ Stop — Save Synth Song":"● Record Synth",
            e->{ if(synthRecording) finishSynthRecord(); else startSynthRecord(false); }));
        p.add(btn("▶ Play Synth Songs",e->playSynthSongs()));
        p.add(btn("■ Stop Synth Songs",e->{session.stopSynthPlaybacks(); status("Synth songs stopped — grid and vocals keep playing.");}));
        p.add(btn("● Record Synth Over Grid + Vocals",e->startSynthRecord(true)));
        p.add(btn("● Record Everything Together",e->startWholeMix()));
        if(capturingMix) p.add(btn("■ Stop — Save Whole Mix",e->stopWholeMix()));
        p.add(btn("■ Stop Vocals",e->{session.stopVocalPlaybacks(); status("Vocals stopped — music keeps playing. Your pattern did not change.");}));
        p.add(btn("■ Stop Vocals + Grid Music",e->stopAll()));
        return p;
    }
    JPanel transport(){
        JPanel p=new JPanel(new FlowLayout(FlowLayout.LEFT,6,4)); p.setBackground(panel);
        p.add(recordPlayDeck());
        p.add(btn("▶ Play Vocals + Grid",e->playPattern(true)));
        p.add(btn("▶ Just Vocals",e->playJustVocals()));
        p.add(btn("▶ Just Music",e->playJustMusic()));
        p.add(lab("BPM")); bpmSpin=new JSpinner(new SpinnerNumberModel(project.getBpm(),30,300,1));
        bpmSpin.addChangeListener(e->{project.setBpm(((Number)bpmSpin.getValue()).doubleValue());
            // Full grid stays at least 5 minutes at the new tempo:
            // extend if needed, never shrink, never move notes.
            if(GridLength.INSTANCE.isFull(pattern().getLengthSteps())){
                int need=wholeSongSteps();
                if(need>pattern().getLengthSteps()) pattern().setLengthSteps(need);
            }
            autosave();}); p.add(bpmSpin);
        p.add(btn("Tap Tempo",e->tapTempo()));
        patternBox=new JComboBox<>(); patternBox.setFocusable(false);
        patternBox.addActionListener(e->{ if(!refreshing && patternBox.getSelectedIndex()>=0){ selPattern=patternBox.getSelectedIndex(); session.setPatternIndex(selPattern); refreshAll(); }});
        p.add(patternBox);
        p.add(btn("+ Pattern",e->{pushUndo(); withAudioLock(()->{ project.getPatterns().add(new Pattern("Pattern "+(project.getPatterns().size()+1),pattern().getLengthSteps(),Channel.Companion.defaultChannels()));
            project.getBlocks().add(new Block(project.getPatterns().size()-1,project.songLengthBars())); selPattern=project.getPatterns().size()-1; session.setPatternIndex(selPattern); }); changed();}));
        p.add(lab("Grid")); gridLenBox=new JComboBox<>(new String[]{"16","32","64","Full"}); gridLenBox.setFocusable(false);
        gridLenBox.addActionListener(e->{ if(!refreshing){ pushUndo(); String pick=(String)gridLenBox.getSelectedItem();
            int n=pick.equals("Full")?wholeSongSteps():Integer.parseInt(pick); pattern().setLengthSteps(n); changed();
            status(n>64?("Full whole-song grid: "+n+" steps, plays through once, no loop.")
                :("Music now starts over every "+n+" steps. The grid always shows all 64 squares \u2014 squares past step "+n+" are dimmed and wait until the loop is longer.")); }});
        p.add(gridLenBox);
        p.add(btn("↩ Undo",e->undo())); p.add(btn("↪ Redo",e->redo()));
        p.add(tog("● Record (overdub keys)",recordArm,on->{recordArm=on; if(on){overdubLayer=Overdub.INSTANCE.beginPass(project,"Keys pass"); playPattern(true);} status(on?"Record ON — play keys over the loop, each pass is a layer.":"Record off.");}));
        return p;
    }
    long lastTap=0; int tapCount=0; long tapStart=0;
    void tapTempo(){ long now=System.currentTimeMillis(); if(now-lastTap>2000){tapCount=0;tapStart=now;}
        tapCount++; lastTap=now; if(tapCount>1){ double bpm=60000.0*(tapCount-1)/(now-tapStart); bpm=Math.max(30,Math.min(300,bpm));
            project.setBpm(bpm); bpmSpin.setValue(bpm); autosave(); status("Tempo "+Math.round(bpm)+" BPM"); } }
    // ---------- refresh / tabs ----------
    void refreshAll(){
        if(tabs==null) return; refreshing=true;
        try{
            int sel=tabs.getSelectedIndex();
            patternBox.removeAllItems(); for(Pattern p:project.getPatterns()) patternBox.addItem(p.getName());
            patternBox.setSelectedIndex(Math.min(selPattern,project.getPatterns().size()-1));
            gridLenBox.setSelectedItem(pattern().getLengthSteps()>64?"Full":String.valueOf(pattern().getLengthSteps()));
            if(bpmSpin!=null && Math.abs(((Number)bpmSpin.getValue()).doubleValue()-project.getBpm())>0.01) bpmSpin.setValue(project.getBpm());
            if(sel!=TAB_DJ&&djTimer!=null) djTimer.stop();
            JPanel content = switch(sel){
                case 0->patternTab(); case 1->keysTab(); case 2->synthTab(); case 3->pianoTab();
                case 4->playlistTab(); case 5->instrumentsTab(); case 6->effectsTab();
                case 7->vocalsTab(); case 8->loopsTab(); case 9->mixerTab(); case 10->djTab();
                default->projectTab();
            };
            JScrollPane sp=scroll(content);
            tabs.setComponentAt(sel,sp); tabs.setSelectedIndex(sel);
            Point pt=scrollPos.get(sel); if(pt!=null) SwingUtilities.invokeLater(()->sp.getViewport().setViewPosition(pt));
            sp.getViewport().addChangeListener(e->scrollPos.put(sel,sp.getViewport().getViewPosition()));
        } finally { refreshing=false; }
    }
    JPanel recordKeysBar(){
        JPanel p=flow();
        if(simpleSession==null) p.add(btn("● Record My Keys",e->startSimpleRecord()));
        else p.add(btn("■ Done — Put It In The Chart ("+simpleSession.noteCount()+" notes)",e->finishSimpleRecord()));
        p.add(btn("Undo Last Take",e->{ if(lastTake!=null){pushUndo(); int n=SimpleRecord.INSTANCE.undoTake(project,lastTake); lastTake=null; changed(); status("Took back "+n+" notes.");} else status("No take to undo yet."); }));
        p.add(lab("Take:")); p.add(combo(new String[]{"Add on top","Replace the row"},takeMode.ordinal(),i->takeMode=TakeMode.values()[i]));
        p.add(lab("Timing:")); p.add(combo(new String[]{"Off (exactly as played)","Light (halfway to the grid)","Full (snap to blocks)"},quantize.ordinal(),i->quantize=QuantizeStrength.values()[i]));
        p.add(tog("Count-in",countIn,on->countIn=on));
        p.add(tog("Metronome clicks",metronome,on->metronome=on));
        p.add(lab("Row to fill: "+channel().displayName()));
        return p;
    }
    void startSimpleRecord(){
        long now=System.currentTimeMillis();
        simpleSession=new SimpleRecordSession(project.getBpm(),selPattern,selRow,now,countIn?SimpleRecord.INSTANCE.countInMs(project.getBpm()):0);
        playPattern(true); status(countIn?"Count-in… get ready, play the keys (computer keyboard or mouse). Tap Done when finished.":"● Recording keys into "+channel().displayName()+" — play! Tap Done when finished.");
        refreshAll();
    }
    void finishSimpleRecord(){
        if(simpleSession==null) return;
        List<PlayedKey> played=simpleSession.finish(System.currentTimeMillis());
        double bpm=simpleSession.getBpm(), offset=simpleSession.getStartOffsetSteps();
        simpleSession=null;
        if(played.isEmpty()){ status("No keys played — nothing changed."); refreshAll(); return; }
        pushUndo();
        lastTake=SimpleRecord.INSTANCE.applyTake(project,selPattern,played,bpm,takeMode,quantize,offset,"Keys take");
        changed(); status(lastTake==null?"Nothing was written — nothing changed."
            :"Chart filled with "+lastTake.getNotesWritten()+" notes. Press Play to hear it.");
    }
    JPanel patternTab(){
        VocalGridRows.INSTANCE.ensure(project);
        JPanel root=vbox();
        Pattern pat=pattern();
        int musicRows=pat.getChannels().size();
        int vocalRows=project.getVocalTracks().size();
        root.add(head("Pattern — "+pat.getName()+"  ("+pat.getLengthSteps()+" steps, only changes when YOU change it)"));
        root.add(lab(musicRows+" music rows + "+vocalRows+" vocal rows under them — add as many as you want, no limit. Vocals are adjusted like the other sounds."));
        root.add(recordKeysBar());
        // Section Loop: one big plain button at the top of the
        // grid. Click it, type the start and end numbers, then
        // Start / Stop / Remove. Numbers stay visible while active.
        JButton sectionLoop=btn(project.getLoopRegionOn()
            ? "🔁 Section Loop: steps "+(project.getLoopStartStep()+1)+" to "+project.getLoopEndStep()+" — replaying"
            : "🔁 Section Loop",
            e->sectionLoopDialog());
        sectionLoop.setFont(new Font("SansSerif",Font.BOLD,18));
        sectionLoop.setMargin(new Insets(10,18,10,18));
        JPanel loopBar=flow(sectionLoop,
            lab(project.getLoopRegionOn()
                ? "Replaying steps "+(project.getLoopStartStep()+1)+" to "+project.getLoopEndStep()
                  +" over and over (green on the grid), music and vocals together. Click Section Loop to change, stop or remove it."
                : "Replay just one part of the song over and over: click, pick a start number and an end number, press Start."));
        root.add(loopBar);
        JPanel tools=flow(
            btn("Beatbox It — mouth beat to blocks",e->startMic("beatbox")),
            btn("Step Input — keys fill blocks",e->stepInputDialog()),
            btn("Layers / Overdub",e->layersDialog()),
            btn("Chord Stamp",e->chordDialog()), btn("Arpeggiator",e->arpDialog()),
            btn("Fill / Roll",e->fillDialog()), btn("Velocity Paint",e->velocityDialog()),
            btn("Groove: swing + humanize",e->{tabs.setSelectedIndex(TAB_EFFECTS);}),
            btn("Clear Row",e->{if(confirm("Clear every block in "+channel().displayName()+"?")){pushUndo(); channel().getNotes().clear(); changed();}}),
            btn("Clear Pattern",e->{if(confirm("Clear every block in this pattern?")){pushUndo(); for(Channel c:pattern().getChannels())c.getNotes().clear(); changed();}}));
        root.add(tools);
        // Highlight / copy / paste over one or many rows.
        JPanel selectBar=flow(
            tog("▦ Select blocks: "+(selectMode?"ON":"OFF"),selectMode,on->{selectMode=on;
                status(on?"Select blocks ON: drag across music rows, vocal rows, or both to highlight — hold near an edge and the grid scrolls with you, so one drag can capture the whole grid. Ctrl+C copy, Ctrl+X cut, Ctrl+V paste, Ctrl+D duplicate."
                         :"Select blocks OFF: drag scrolls the grid (middle-button drag pans any time), click squares to add/remove blocks, click a vocal block to choose it. The highlight stays put."); refreshAll();}),
            smallBtn("Copy",e->copySelection()),
            smallBtn("Cut",e->cutSelection()),
            smallBtn("Paste",e->pasteSelectedCell()),
            smallBtn("Paste at Playhead",e->pasteAtPlayhead()),
            smallBtn("Paste Repeat…",e->pasteRepeatDialog()),
            smallBtn("Duplicate",e->duplicateSelectionAction()),
            smallBtn("Delete Highlight",e->deleteSelectionAction()),
            smallBtn("Clear Highlight",e->{selection=null; refreshAll(); status("Highlight cleared.");}),
            tog("✋ Drag blocks: "+(dragCopy?"COPY":"MOVE"),dragCopy,on->{dragCopy=on; refreshAll();
                status(on?"Drag COPY on: dragging a block or highlight duplicates it, originals stay."
                         :"Drag MOVE on: dragging a block or highlight moves it. Ctrl+Z undoes.");}),
            lab(selection==null?"No highlight yet.":"Highlighted: "+selection.getRowCount()+" rows × "+selection.getStepCount()+" steps from step "+(selection.getStepStart()+1)+"."));
        root.add(selectBar);
        // Select by numbers — no dragging needed (v3.21).
        JTextField firstRowF=new JTextField(4), lastRowF=new JTextField(4);
        JTextField startSqF=new JTextField(5), endSqF=new JTextField(5);
        JTextField startBarF=new JTextField(4), endBarF=new JTextField(4);
        for(JTextField f:new JTextField[]{firstRowF,lastRowF,startSqF,endSqF,startBarF,endBarF}){
            f.setFont(new Font("SansSerif",Font.BOLD,14)); }
        JPanel numbersBar=flow(lab("Select by numbers — First row:"),firstRowF,
            lab("Last row:"),lastRowF,
            smallBtn("All rows",e->{firstRowF.setText(""); lastRowF.setText("");
                status("All rows — now type squares or bars and press Select.");}),
            lab("Start square:"),startSqF,lab("End square:"),endSqF,
            smallBtn("Select these squares",e->selectByNumbers(
                TouchSelect.INSTANCE.manualBySquares(startSqF.getText(),endSqF.getText(),
                    firstRowF.getText(),lastRowF.getText(),
                    musicRows+vocalRows,GridLength.INSTANCE.columnsShown(pat.getLengthSteps())))),
            lab("Start bar:"),startBarF,lab("End bar:"),endBarF,
            smallBtn("Select these bars",e->selectByNumbers(
                TouchSelect.INSTANCE.manualByBars(startBarF.getText(),endBarF.getText(),
                    firstRowF.getText(),lastRowF.getText(),
                    musicRows+vocalRows,GridLength.INSTANCE.columnsShown(pat.getLengthSteps()),
                    project.getStepsPerBar()))),
            lab("(blank rows = all rows; bar 1 = squares 1–"+project.getStepsPerBar()+")"));
        root.add(numbersBar);
        // Vocal rows + chosen vocal block.
        VocalTrack chosen=track();
        JPanel vocalBar=flow(
            smallBtn("+ Add Vocal Row",e->{pushUndo(); int idx=VocalGridRows.INSTANCE.addRow(project,null);
                selTrack=idx; vocalRowSelected=true; changed();
                status("Vocal row added: "+project.getVocalTracks().get(idx).getName()+" — "+project.getVocalTracks().size()+" vocal rows now.");}),
            smallBtn("Duplicate Vocal Row",e->{pushUndo(); int idx=VocalGridRows.INSTANCE.duplicateRow(project,selTrack);
                if(idx>=0){selTrack=idx; vocalRowSelected=true; changed();
                    status("Vocal row duplicated with its blocks: "+project.getVocalTracks().get(idx).getName()+". Adjust it its own way.");}}),
            smallBtn("● Record Vocals Over Music (chosen row)",e->startMic("vocalOver")),
            smallBtn("■ Stop Vocals",e->{session.stopVocalPlaybacks(); status("Vocals stopped — grid keeps playing.");}),
            lab("Chosen vocal row: "+chosen.getName()+"  ·  chosen square: step "+(selStep+1)
                +(selVocalClip==null?"  ·  no vocal block chosen (click one).":
                  "  ·  block: "+selVocalClip.getFileName().replace(".wav","")+" at step "+((int)selVocalClip.startStep(project.getStepsPerBar())+1)+".")));
        root.add(vocalBar);
        JPanel blockBar=flow(
            lab("Vocal block:"),
            smallBtn("Move Block Here",e->moveBlockHere()),
            smallBtn("Copy Block Here",e->copyBlockHere()),
            smallBtn("Remove Block",e->removeBlockAction()),
            smallBtn("Split Block Here",e->splitBlockHere()),
            smallBtn("✂ Clip Edit Panel",e->{vocalPanelOpen=true; vocalPanelRow=selTrack; vocalRowSelected=true; refreshAll();
                status("Voice clip editing is in the full vocal panel below: copy a part, paste insert / overwrite / overlay, take out a part, edit a small part only.");}),
            smallBtn("Trim Start +1 step",e->trimBlockAction(1,0)),
            smallBtn("Trim Start −1 step",e->trimBlockAction(-1,0)),
            smallBtn("Trim End +1 step",e->trimBlockAction(0,1)),
            smallBtn("Trim End −1 step",e->trimBlockAction(0,-1)),
            lab("Click a vocal block, click where it should go, then Move/Copy Block Here — or drag the block."));
        root.add(blockBar);
        // Row headers + grid in ONE scroll pane (row header view), so
        // music and vocal rows line up with their grid lines exactly.
        JPanel headers=vbox(); headers.setPreferredSize(new Dimension(650,GRID_HEADER_H+(musicRows+vocalRows)*34));
        JPanel spacer=new JPanel(new FlowLayout(FlowLayout.LEFT,4,0)); spacer.setBackground(panel);
        spacer.setPreferredSize(new Dimension(650,GRID_HEADER_H)); spacer.setMaximumSize(new Dimension(650,GRID_HEADER_H));
        spacer.add(lab("Music rows, then vocal rows ↓")); headers.add(spacer);
        for(int i=0;i<musicRows;i++){
            final int idx=i; Channel c=pat.getChannels().get(i);
            JPanel row=new JPanel(new FlowLayout(FlowLayout.LEFT,3,2));
            row.setBackground(!vocalRowSelected&&i==selRow?new Color(80,44,105):panel);
            row.setPreferredSize(new Dimension(650,34)); row.setMaximumSize(new Dimension(650,34));
            JButton name=smallBtn((i+1)+". "+c.displayName(),e->{selRow=idx; vocalRowSelected=false; refreshAll(); status("Row chosen: "+c.displayName()+". Keys sound like this row.");});
            name.setPreferredSize(new Dimension(140,28)); row.add(name);
            JButton shape=smallBtn("🎛 Shape",e->{selRow=idx; vocalRowSelected=false; shapeDialog(idx);});
            shape.setPreferredSize(new Dimension(66,28)); row.add(shape);
            JButton held=smallBtn("〰 Held",e->{selRow=idx; vocalRowSelected=false; openHeldPanel(idx);});
            held.setPreferredSize(new Dimension(62,28)); row.add(held);
            JSlider vol=new JSlider(0,100,(int)(c.getVolume()*100)); vol.setFocusable(false); vol.setPreferredSize(new Dimension(64,24));
            vol.addChangeListener(e->{c.setVolume(vol.getValue()/100f); autosave();});
            row.add(lab("Vol")); row.add(vol);
            row.add(smallTog("Mute",c.getMute(),on->{c.setMute(on); autosave();}));
            row.add(smallTog("Solo",c.getSolo(),on->{c.setSolo(on); autosave();}));
            headers.add(row);
        }
        for(int i=0;i<vocalRows;i++){
            final int idx=i; VocalTrack t=project.getVocalTracks().get(i);
            JPanel row=new JPanel(new FlowLayout(FlowLayout.LEFT,3,2));
            row.setBackground(vocalRowSelected&&i==selTrack?new Color(24,84,88):new Color(22,48,54));
            row.setPreferredSize(new Dimension(650,34)); row.setMaximumSize(new Dimension(650,34));
            JButton name=smallBtn("🎤 "+t.getName(),e->{selTrack=idx; vocalRowSelected=true; vocalPanelRow=idx; refreshAll();
                status("Vocal row chosen: "+t.getName()+". Recording lands on this row at the playhead / chosen square (step "+(selStep+1)+").");});
            name.setPreferredSize(new Dimension(140,28)); row.add(name);
            JButton adjust=smallBtn(vocalPanelOpen&&vocalPanelRow==idx?"Adjust ▾":"Adjust ▸",e->{
                selTrack=idx; vocalRowSelected=true;
                Integer open=vocalPanelOpen?project.getVocalTracks().get(vocalPanelRow).getId():null;
                Integer now=GridVocalPanel.INSTANCE.toggle(open,t.getId());
                vocalPanelOpen=now!=null; vocalPanelRow=idx; refreshAll();
                status(vocalPanelOpen?"Full vocal panel for "+t.getName()+" — every adjustment, live while it plays, no Apply."
                                     :"Vocal panel closed.");});
            adjust.setPreferredSize(new Dimension(78,28)); row.add(adjust);
            JSlider vol=new JSlider(0,150,(int)(t.getVolume()*100)); vol.setFocusable(false); vol.setPreferredSize(new Dimension(56,24));
            vol.addChangeListener(e->{t.setVolume(vol.getValue()/100f); autosave();});
            row.add(lab("Vol")); row.add(vol);
            row.add(smallTog("Mute",t.getMute(),on->{t.setMute(on); autosave();}));
            row.add(smallTog("Solo",t.getSolo(),on->{t.setSolo(on); autosave();}));
            JButton remove=smallBtn("Remove",e->removeVocalRow(idx));
            remove.setPreferredSize(new Dimension(66,28)); row.add(remove);
            headers.add(row);
        }
        headers.add(flow(btn("+ Add Channel — no limit (109 instruments)",e->addRowDialog()),
            btn("Sound ▾",e->instrumentPicker(selRow,false)),
            btn("🎛 Shape Sound (chosen row)",e->shapeDialog(selRow)),
            btn("Rename Row",e->{String n=ask("Name for this row:",channel().displayName()); if(n!=null){pushUndo(); channel().setName(n); changed();}}),
            btn("Duplicate Row",e->{pushUndo(); int idx=Rows.INSTANCE.duplicateRow(project,selRow);
                if(idx>=0){selRow=Math.min(idx,pattern().getChannels().size()-1); vocalRowSelected=false; changed();
                    String w=Rows.INSTANCE.cpuWarning(pattern().getChannels().size());
                    status("Row duplicated — "+pattern().getChannels().size()+" rows now, no limit."+(w==null?"":" "+w));}}),
            btn("Remove Row",e->{if(!Rows.INSTANCE.canRemove(pat.getChannels().size())){status("A song needs at least one row — the last row cannot be removed.");return;}
                if(confirm("Remove row "+(selRow+1)+" ("+channel().displayName()+") from every pattern? Its blocks and automation go too. Undo can bring it back."))
                    {pushUndo(); if(Rows.INSTANCE.removeRow(project,selRow)){selRow=Math.max(0,Math.min(selRow,pattern().getChannels().size()-1)); changed();
                        status("Row removed — "+pattern().getChannels().size()+" rows left.");}}})));
        JPanel grid=new JPanel(){ protected void paintComponent(Graphics g){super.paintComponent(g); paintGrid(g);} };
        patternGridPanel=grid;
        grid.setBackground(new Color(24,18,32));
        grid.setPreferredSize(new Dimension(GridLength.INSTANCE.columnsShown(pat.getLengthSteps())*GRID_CELL_W,
            GRID_HEADER_H+(musicRows+vocalRows)*34));
        grid.addMouseListener(new MouseAdapter(){
            public void mousePressed(MouseEvent e){ gridPressed(e); }
            public void mouseReleased(MouseEvent e){ gridReleased(e); }
            public void mouseClicked(MouseEvent e){ gridClick(e,grid); }
        });
        grid.addMouseMotionListener(new MouseMotionAdapter(){
            public void mouseDragged(MouseEvent e){ gridDragged(e); }
            public void mouseMoved(MouseEvent e){
                int[] cell=gridRowStep(e);
                boolean grab=false;
                if(cell!=null && !selectMode){
                    if(selection!=null && selection.contains(cell[0],cell[1])) grab=true;
                    else if(cell[0]>=musicRowCount()) grab=vocalBlockAt(cell[0]-musicRowCount(),cell[1])!=null;
                    else { for(NoteEvent n:pattern().getChannels().get(cell[0]).getNotes())
                        if(Math.round(n.getStartStep())==cell[1]){grab=true;break;} }
                }
                grid.setCursor(Cursor.getPredefinedCursor(grab?Cursor.MOVE_CURSOR:Cursor.DEFAULT_CURSOR));
            }
        });
        JScrollPane gridScroll=new JScrollPane(grid);
        patternGridScroll=gridScroll;
        gridScroll.setRowHeaderView(headers);
        gridScroll.getVerticalScrollBar().setUnitIncrement(24);
        gridScroll.getHorizontalScrollBar().setUnitIncrement(GRID_CELL_W);
        int gridH=Math.min(580,GRID_HEADER_H+(musicRows+vocalRows)*34+28);
        gridScroll.setPreferredSize(new Dimension(1500,gridH));
        gridScroll.setMaximumSize(new Dimension(4000,gridH+40));
        JPanel main=new JPanel(new BorderLayout()); main.setBackground(bg);
        main.add(gridScroll,BorderLayout.CENTER);
        root.add(main);
        if(heldPanelOpen && heldNote!=null){
            root.add(heldTonePanel());
        } else {
            root.add(flow(btn("〰 Held Tone / Long Tone — one tone held through many blocks, pitch bending",
                e->openHeldPanel(selRow)),
                lab("Pick a music row, press 〰 Held on it: choose how many blocks it holds, start/end pitch, bend shape — witch house drone, industrial siren, deep sub. Heard live.")));
        }
        if(vocalPanelOpen){
            vocalPanelRow=Math.max(0,Math.min(vocalPanelRow,project.getVocalTracks().size()-1));
            root.add(vocalPanelPanel(vocalPanelRow));
        } else {
            root.add(flow(btn("🎛 Open Full Vocal Panel — "+track().getName()+" (every adjustment, live)",
                e->{vocalPanelOpen=true; vocalPanelRow=selTrack; vocalRowSelected=true; refreshAll();}),
                lab("All vocal adjustments, filters and voice effects for the chosen vocal row, right here on the grid. Changes are heard right away — no Apply, no restart.")));
        }
        root.add(head("Play a vocal row with the grid"));
        JPanel vt=flow();
        for(int i=0;i<project.getVocalTracks().size();i++){ VocalTrack t=project.getVocalTracks().get(i); final int id=t.getId();
            int takes=TrackMix.INSTANCE.takesOn(project,id).size();
            vt.add(btn("▶ Play Vocal Row "+(i+1)+" — "+t.getName()+" ("+takes+" blocks)",e->{
                session.setPatternVocalTrackId(id); session.setPatternVocals(true); session.setMode(PlayMode.PATTERN);
                session.clearAuditionOverrides(); session.seekStep(0); startAudio();
                status("Playing "+t.getName()+" with the grid music. ■ Stop Vocals stops just the vocals.");}));
        }
        vt.add(btn("■ Stop Vocals",e->{session.stopVocalPlaybacks(); status("Vocals stopped — grid keeps playing.");}));
        vt.add(btn("● Record Whole Mix (bounce)",e->startWholeMix()));
        if(capturingMix) vt.add(btn("■ Stop — Save Whole Mix",e->stopWholeMix()));
        root.add(vt);
        root.add(lab("〰 Held on a music row makes one long held tone through many blocks with bending pitch. Click a square to add/remove a music block. Drag any block — music or vocal — to move it (✋ Drag COPY duplicates instead); drag inside a highlight to move the whole highlight. 🎛 Shape on a music row and Adjust on a vocal row open every effect for that row, one click, heard live while it plays. ▦ Select blocks ON + drag highlights one or many rows — hold near an edge and the grid scrolls with the highlight; middle-button drag pans any time; or select by typed numbers. Copy/Cut/Paste (Ctrl+C/X/V/D, Ctrl+Z undo). Right-click a music block to adjust just that block. ★ = block has its own tweak."));
        return root;
    }
    double vocalBlockDuration(VocalClip c){
        if(c.getDurationSteps()>0) return c.getDurationSteps();
        float[] a=vocalAudio.get(c.getFileName());
        if(a!=null) return Math.max(1,VocalGridRows.INSTANCE.durationStepsFor(a.length,project.getBpm()));
        return project.getStepsPerBar();
    }
    VocalClip vocalBlockAt(int vocalRow,int step){
        if(vocalRow<0||vocalRow>=project.getVocalTracks().size()) return null;
        int id=project.getVocalTracks().get(vocalRow).getId();
        VocalClip found=null;
        for(VocalClip c:project.getVocalClips()){
            if(c.getTrackId()!=id) continue;
            double start=c.startStep(project.getStepsPerBar());
            if(step>=Math.floor(start)&&step<start+vocalBlockDuration(c)) found=c;
        }
        return found;
    }
    void paintGrid(Graphics g){
        VocalGridRows.INSTANCE.ensure(project);
        Pattern pat=pattern(); int loop=pat.getLengthSteps(), steps=GridLength.INSTANCE.columnsShown(loop);
        int musicRows=pat.getChannels().size(), vocalRows=project.getVocalTracks().size();
        int rows=musicRows+vocalRows;
        int cw=GRID_CELL_W, ch=34;
        g.setFont(new Font("SansSerif",Font.BOLD,12));
        java.awt.Rectangle clip=g.getClipBounds(); int s0=clip==null?0:Math.max(0,clip.x/cw-1), s1=clip==null?steps:Math.min(steps,(clip.x+clip.width)/cw+2);
        for(int s=s0;s<s1;s++){ g.setColor(s==loop?new Color(255,80,80):s>=loop?new Color(120,100,150):s%16==0?new Color(200,140,255):fg);
            g.drawString((s==loop?"\u21a9":"")+(s+1),s*cw+4,14); }
        g.translate(0,GRID_HEADER_H);
        int r0=clip==null?0:Math.max(0,(clip.y-GRID_HEADER_H)/ch-1);
        int r1=clip==null?rows:Math.min(rows,(clip.y-GRID_HEADER_H+clip.height)/ch+2);
        for(int r=r0;r<r1;r++){
            boolean vocal=r>=musicRows;
            for(int s=s0;s<s1;s++){
                if(vocal) g.setColor(s>=loop?new Color(14,26,28):(vocalRowSelected&&r-musicRows==selTrack)?new Color(26,72,76):(s%16<8?new Color(20,44,48):new Color(16,36,40)));
                else g.setColor(s>=loop?new Color(20,15,28):(!vocalRowSelected&&r==selRow)?new Color(70,40,90):(s%16<8?new Color(38,28,52):new Color(30,22,44)));
                g.fillRect(s*cw+1,r*ch+1,cw-2,ch-2);
            }
            if(!vocal){
                Channel c=pat.getChannels().get(r);
                for(NoteEvent n:c.getNotes()){ int s=(int)Math.round(n.getStartStep()); if(s<0||s>=steps)continue;
                    boolean heldOn=n.getHeldTone()!=null&&n.getHeldTone().getEnabled();
                    if(heldOn){
                        // Held Tone: one long block spanning its length,
                        // with the pitch bend drawn inside it.
                        int w=Math.max(cw-4,(int)Math.round(n.getLengthSteps()*cw)-4);
                        g.setColor(new Color(40,200,190));
                        g.fillRoundRect(s*cw+2,r*ch+5,w,ch-10,6,6);
                        g.setColor(new Color(10,40,44)); g.setFont(new Font("SansSerif",Font.BOLD,11));
                        g.drawString("〰",(s*cw)+5,r*ch+17);
                        g.setColor(new Color(10,60,66));
                        int px=s*cw+4, py=r*ch+ch/2;
                        for(int k=1;k<=24;k++){
                            double frac=k/24.0;
                            double semis=HeldTone.INSTANCE.pitchAt(n.getHeldTone(),frac);
                            int x=s*cw+4+(int)((w-8)*frac);
                            int y=r*ch+ch/2-(int)Math.max(-9,Math.min(9,semis*0.75));
                            g.drawLine(px,py,x,y); px=x; py=y;
                        }
                        if(n.hasBlockAdjustments()){g.setColor(Color.BLACK); g.drawString("★",s*cw+w-13,r*ch+16);}
                        continue;
                    }
                    g.setColor(s>=loop?new Color(110,90,140):n.hasBlockAdjustments()?new Color(255,180,60):accent);
                    g.fillRoundRect(s*cw+2,r*ch+5,cw-4,ch-10,6,6);
                    if(n.hasBlockAdjustments()){g.setColor(Color.BLACK); g.setFont(new Font("SansSerif",Font.BOLD,11)); g.drawString("★",s*cw+3,r*ch+16);} }
                if(stepInputOn && r==stepInput.getChannelIndex()){ g.setColor(Color.CYAN); g.drawRect(stepInput.getStep()*cw+1,r*ch+1,cw-2,ch-2); }
            }
        }
        // Vocal blocks: drawn spanning their length on their row.
        Color[] vocalColors={new Color(255,60,120),new Color(255,150,50),new Color(40,220,200),
            new Color(170,110,255),new Color(120,230,90),new Color(80,170,255)};
        for(int vr=0;vr<vocalRows;vr++){
            int r=musicRows+vr; if(r<r0||r>=r1) continue;
            int id=project.getVocalTracks().get(vr).getId();
            for(VocalClip c:project.getVocalClips()){
                if(c.getTrackId()!=id) continue;
                double start=c.startStep(project.getStepsPerBar());
                double dur=vocalBlockDuration(c);
                int x=(int)Math.round(start*cw), w=Math.max(cw-6,(int)Math.round(dur*cw)-4);
                if(x+w<s0*cw||x>s1*cw) continue;
                Color base=vocalColors[vr%vocalColors.length];
                g.setColor(c.getMute()?base.darker().darker():base);
                g.fillRoundRect(x+2,r*ch+4,w,ch-8,8,8);
                if(c==selVocalClip){ g.setColor(Color.WHITE); g.drawRoundRect(x+1,r*ch+3,w+1,ch-7,8,8); g.drawRoundRect(x+2,r*ch+4,w-1,ch-9,8,8); }
                if(w>56){ g.setColor(Color.BLACK); g.setFont(new Font("SansSerif",Font.BOLD,11));
                    String label="🎤 "+c.getFileName().replace(".wav","")+(c.getMute()?" (muted)":"");
                    int maxChars=Math.max(4,w/7);
                    if(label.length()>maxChars) label=label.substring(0,maxChars-1)+"…";
                    g.drawString(label,x+7,r*ch+21); }
            }
        }
        // Loop Region highlight: green wash + boundary lines.
        if(project.getLoopRegionOn()
                && LoopRegion.INSTANCE.problem(project.getLoopStartStep(),project.getLoopEndStep())==null){
            int lx=project.getLoopStartStep()*cw;
            int lw=(project.getLoopEndStep()-project.getLoopStartStep())*cw;
            g.setColor(new Color(80,255,140,36)); g.fillRect(lx,0,lw,rows*ch);
            g.setColor(new Color(80,255,140));
            g.fillRect(lx-1,0,3,rows*ch); g.fillRect(lx+lw-2,0,3,rows*ch);
        }
        // Highlight overlay.
        if(selection!=null){
            int x=selection.getStepStart()*cw, y=selection.getRowStart()*ch;
            int w=selection.getStepCount()*cw, h=selection.getRowCount()*ch;
            g.setColor(new Color(255,220,80,45)); g.fillRect(x,y,w,h);
            g.setColor(new Color(255,220,80)); g.drawRect(x,y,w-1,h-1); g.drawRect(x+1,y+1,w-3,h-3);
        }
        // Drag ghost: where the block/highlight will land.
        if(dragGhostRow>=0 && dragGhostStep>=0 && (dragMusicNote!=null||dragVocalClip!=null||dragHighlight)){
            g.setColor(dragCopy?new Color(80,170,255,90):new Color(120,255,180,90));
            if(dragHighlight && selection!=null){
                int gx=dragGhostStep*cw, gy=dragGhostRow*ch;
                g.fillRect(gx,gy,selection.getStepCount()*cw,selection.getRowCount()*ch);
                g.setColor(dragCopy?new Color(80,170,255):new Color(120,255,180));
                g.drawRect(gx,gy,selection.getStepCount()*cw-1,selection.getRowCount()*ch-1);
            } else if(dragVocalClip!=null){
                int w=Math.max(cw-6,(int)Math.round(vocalBlockDuration(dragVocalClip)*cw)-4);
                g.fillRoundRect(dragGhostStep*cw+2,dragGhostRow*ch+4,w,ch-8,8,8);
            } else {
                g.fillRoundRect(dragGhostStep*cw+2,dragGhostRow*ch+5,cw-4,ch-10,6,6);
            }
        }
        // Chosen square.
        g.setColor(new Color(255,255,255,160));
        g.drawRect(selStep*cw+1,unifiedSelectedRow()*ch+1,cw-3,ch-3);
        g.setColor(new Color(150,90,220));
        for(int s=0;s<=steps;s+=16) g.fillRect(s*cw-1,0,2,rows*ch);
        g.setColor(new Color(40,220,200)); g.fillRect(0,musicRows*ch-1,steps*cw,2); // music | vocals seam
        g.setColor(new Color(255,60,80)); g.fillRect(loop*cw-2,0,4,rows*ch); // start-over boundary
        if(transportPlaying){ try{ int s=Math.min(Math.max(0,steps-1),(int)Math.floor(session.getPlayheadStep())); g.setColor(new Color(120,255,180)); g.fillRect(s*cw,0,2,rows*ch); }catch(Throwable ignored){ /* A playhead hiccup must never crash the app. */ } }
    }
    int[] gridRowStep(MouseEvent e){
        Pattern pat=pattern(); int steps=GridLength.INSTANCE.columnsShown(pat.getLengthSteps());
        int totalRows=pat.getChannels().size()+project.getVocalTracks().size();
        int s=e.getX()/GRID_CELL_W, r=(e.getY()-GRID_HEADER_H)/34;
        if(r<0||r>=totalRows||s<0||s>=steps) return null;
        return new int[]{r,s};
    }
    void chooseCell(int row,int step){
        selStep=step;
        if(row>=musicRowCount()){ selTrack=Math.min(row-musicRowCount(),project.getVocalTracks().size()-1); vocalRowSelected=true; }
        else { selRow=row; vocalRowSelected=false; }
    }
    int[] gridCellClamped(MouseEvent e){
        Pattern pat=pattern();
        int steps=GridLength.INSTANCE.columnsShown(pat.getLengthSteps());
        int totalRows=pat.getChannels().size()+project.getVocalTracks().size();
        kotlin.Pair<Integer,Integer> c=TouchSelect.INSTANCE.cellClamped(
            e.getX(),e.getY(),GRID_CELL_W,34,GRID_HEADER_H,steps,totalRows);
        return c==null?null:new int[]{c.getFirst(),c.getSecond()};
    }
    // While highlighting, holding the pointer near any edge of the
    // visible grid scrolls the grid that way (faster closer to the
    // edge, diagonal in corners) and the highlight keeps extending
    // across everything that scrolls past — even held still.
    void startSelectAutoScroll(){
        stopSelectAutoScroll();
        selectAutoScroll=new javax.swing.Timer(30,e->{
            if(!dragSelecting||patternGridScroll==null||lastSelectPoint==null){
                stopSelectAutoScroll(); return; }
            JViewport vp=patternGridScroll.getViewport();
            Point pos=vp.getViewPosition(); Dimension ext=vp.getExtentSize();
            TouchSelect.EdgeScroll d=TouchSelect.INSTANCE.edgeScroll(
                lastSelectPoint.x,lastSelectPoint.y,
                pos.x,pos.y,pos.x+ext.width,pos.y+ext.height,80f,30f);
            if(d.isZero()) return;
            Dimension view=vp.getViewSize();
            int nx=TouchSelect.INSTANCE.clampScroll(pos.x+d.getDx(),
                Math.max(0,view.width-ext.width));
            int ny=TouchSelect.INSTANCE.clampScroll(pos.y+d.getDy(),
                Math.max(0,view.height-ext.height));
            if(nx==pos.x&&ny==pos.y) return;
            vp.setViewPosition(new Point(nx,ny));
            // Pointer stays put on screen; in grid coordinates it
            // moved with the scroll, so the highlight grows.
            lastSelectPoint=new Point(lastSelectPoint.x+(nx-pos.x),
                lastSelectPoint.y+(ny-pos.y));
            Pattern pat=pattern();
            int steps=GridLength.INSTANCE.columnsShown(pat.getLengthSteps());
            int totalRows=pat.getChannels().size()+project.getVocalTracks().size();
            kotlin.Pair<Integer,Integer> c=TouchSelect.INSTANCE.cellClamped(
                lastSelectPoint.x,lastSelectPoint.y,GRID_CELL_W,34,GRID_HEADER_H,
                steps,totalRows);
            if(c!=null) selection=new GridSelectionRect(dragRow,c.getFirst(),
                dragStep,c.getSecond());
            if(patternGridPanel!=null) patternGridPanel.repaint();
        });
        selectAutoScroll.start();
    }
    void stopSelectAutoScroll(){
        if(selectAutoScroll!=null){ selectAutoScroll.stop(); selectAutoScroll=null; }
    }
    void selectByNumbers(TouchSelect.ManualResult r){
        if(r.getProblem()!=null){ status(r.getProblem()); return; }
        selection=r.getSelection(); selectMode=false;
        chooseCell(selection.getRowStart(),selection.getStepStart());
        GridClipboard picked=GridSelection.INSTANCE.capture(project,selPattern,
            musicRowCount(),selection);
        status("Highlighted "+selection.getRowCount()+" rows × "
            +selection.getStepCount()+" steps from square "
            +(selection.getStepStart()+1)+" — "+picked.describe()
            +". Copy (Ctrl+C), Cut (Ctrl+X), Duplicate (Ctrl+D) or Delete."
            +(r.getNote()==null?"":" "+r.getNote()));
        refreshAll();
        // Scroll the start of the highlight on screen.
        SwingUtilities.invokeLater(()->{ if(patternGridScroll!=null&&selection!=null){
            JViewport vp=patternGridScroll.getViewport();
            Dimension view=vp.getViewSize(), ext=vp.getExtentSize();
            int nx=TouchSelect.INSTANCE.clampScroll(
                selection.getStepStart()*GRID_CELL_W-40,
                Math.max(0,view.width-ext.width));
            int ny=TouchSelect.INSTANCE.clampScroll(
                GRID_HEADER_H+selection.getRowStart()*34-40,
                Math.max(0,view.height-ext.height));
            vp.setViewPosition(new Point(nx,ny)); }});
    }
    void gridPressed(MouseEvent e){
        // Middle-button drag pans the grid any time, even while
        // highlighting (two-finger pan on a touchscreen laptop).
        if(SwingUtilities.isMiddleMouseButton(e) && patternGridScroll!=null){
            panningGrid=true; panStartPoint=e.getPoint();
            panStartView=patternGridScroll.getViewport().getViewPosition();
            if(patternGridPanel!=null) patternGridPanel.setCursor(
                Cursor.getPredefinedCursor(Cursor.MOVE_CURSOR));
            return;
        }
        int[] cell=gridRowStep(e);
        if(cell==null && (selectMode||e.isShiftDown())) cell=gridCellClamped(e);
        if(cell==null) return;
        justDraggedVocal=false; justDraggedBlock=false;
        dragGhostRow=-1; dragGhostStep=-1;
        if(selectMode||e.isShiftDown()){
            dragSelecting=true; dragRow=cell[0]; dragStep=cell[1];
            lastSelectPoint=e.getPoint(); startSelectAutoScroll();
            selection=new GridSelectionRect(cell[0],cell[0],cell[1],cell[1]);
            chooseCell(cell[0],cell[1]);
            if(patternGridPanel!=null) patternGridPanel.repaint();
            return;
        }
        if(SwingUtilities.isRightMouseButton(e)) return;
        // Grab inside a highlight: drag the whole highlight.
        if(selection!=null && selection.contains(cell[0],cell[1])){
            dragHighlight=true; dragGrabRow=cell[0]; dragGrabStep=cell[1];
            dragGhostRow=selection.getRowStart(); dragGhostStep=selection.getStepStart();
            return;
        }
        if(cell[0]>=musicRowCount()){
            VocalClip block=vocalBlockAt(cell[0]-musicRowCount(),cell[1]);
            if(block!=null){
                dragVocalClip=block;
                dragVocalGrabOffset=cell[1]-(int)Math.floor(block.startStep(project.getStepsPerBar()));
                dragGhostRow=cell[0];
                dragGhostStep=Math.max(0,cell[1]-dragVocalGrabOffset);
            }
        } else {
            for(NoteEvent n:pattern().getChannels().get(cell[0]).getNotes()){
                if(Math.round(n.getStartStep())==cell[1]){
                    dragMusicNote=n; dragMusicFromRow=cell[0];
                    dragGhostRow=cell[0]; dragGhostStep=cell[1];
                    break;
                }
            }
        }
    }
    void gridDragged(MouseEvent e){
        if(panningGrid && patternGridScroll!=null){
            JViewport vp=patternGridScroll.getViewport();
            Dimension view=vp.getViewSize(), ext=vp.getExtentSize();
            kotlin.Pair<Integer,Integer> t=TouchSelect.INSTANCE.panTarget(
                panStartView.x,panStartView.y,panStartPoint.x,panStartPoint.y,
                e.getX(),e.getY(),
                Math.max(0,view.width-ext.width),Math.max(0,view.height-ext.height));
            vp.setViewPosition(new Point(t.getFirst(),t.getSecond()));
            return;
        }
        if(dragSelecting){
            lastSelectPoint=e.getPoint();
            int[] cell=gridCellClamped(e); if(cell==null) return;
            selection=new GridSelectionRect(dragRow,cell[0],dragStep,cell[1]);
            if(patternGridPanel!=null) patternGridPanel.repaint();
            return;
        }
        int[] cell=gridRowStep(e); if(cell==null) return;
        if(dragHighlight && selection!=null){
            dragGhostRow=Math.max(0,selection.getRowStart()+(cell[0]-dragGrabRow));
            dragGhostStep=Math.max(0,selection.getStepStart()+(cell[1]-dragGrabStep));
            if(patternGridPanel!=null) patternGridPanel.repaint();
            return;
        }
        if(dragVocalClip!=null){
            dragGhostRow=cell[0];
            dragGhostStep=Math.max(0,cell[1]-dragVocalGrabOffset);
            if(patternGridPanel!=null) patternGridPanel.repaint();
            return;
        }
        if(dragMusicNote!=null){
            dragGhostRow=cell[0]; dragGhostStep=cell[1];
            if(patternGridPanel!=null) patternGridPanel.repaint();
        }
    }
    void gridReleased(MouseEvent e){
        int[] cell=gridRowStep(e);
        if(panningGrid){ panningGrid=false;
            if(patternGridPanel!=null) patternGridPanel.setCursor(
                Cursor.getPredefinedCursor(Cursor.DEFAULT_CURSOR));
            return; }
        if(dragSelecting){
            dragSelecting=false; stopSelectAutoScroll();
            if(selection!=null){
                GridClipboard picked=GridSelection.INSTANCE.capture(project,selPattern,musicRowCount(),selection);
                status("Highlighted "+selection.getRowCount()+" rows × "+selection.getStepCount()+" steps — "+picked.describe()
                    +". Copy (Ctrl+C), Cut (Ctrl+X), Duplicate (Ctrl+D) or Delete.");
            }
            refreshAll(); return;
        }
        if(dragHighlight){
            dragHighlight=false;
            int gr=dragGhostRow, gs=dragGhostStep; dragGhostRow=-1; dragGhostStep=-1;
            if(selection!=null && cell!=null){
                int dRow=gr-selection.getRowStart(), dStep=gs-selection.getStepStart();
                if(dRow!=0||dStep!=0){
                    String snap=ProjectIO.INSTANCE.save(project);
                    GridDrag.Result r=dragCopy
                        ? GridDrag.INSTANCE.copyHighlight(project,selPattern,musicRowCount(),selection,dRow,dStep)
                        : GridDrag.INSTANCE.moveHighlight(project,selPattern,musicRowCount(),selection,dRow,dStep);
                    justDraggedBlock=true;
                    if(r.getSuccess()){
                        pushUndoSnapshot(snap);
                        selection=new GridSelectionRect(selection.getRowStart()+dRow,
                            selection.getRowEnd()+dRow,selection.getStepStart()+dStep,
                            selection.getStepEnd()+dStep);
                        selStep=selection.getStepStart(); changed();
                    }
                    status(r.getMessage());
                }
            }
            return;
        }
        if(dragMusicNote!=null){
            NoteEvent note=dragMusicNote; int fromRow=dragMusicFromRow;
            dragMusicNote=null; dragMusicFromRow=-1;
            int gr=dragGhostRow, gs=dragGhostStep; dragGhostRow=-1; dragGhostStep=-1;
            if(cell!=null && (gr!=fromRow||gs!=(int)Math.round(note.getStartStep()))){
                String snap=ProjectIO.INSTANCE.save(project);
                GridDrag.Result r=dragCopy
                    ? GridDrag.INSTANCE.copyMusicBlock(project,selPattern,fromRow,note,gr,gs)
                    : GridDrag.INSTANCE.moveMusicBlock(project,selPattern,fromRow,note,gr,gs);
                justDraggedBlock=true;
                if(r.getSuccess()){
                    pushUndoSnapshot(snap);
                    selRow=Math.min(gr,musicRowCount()-1); selStep=gs;
                    vocalRowSelected=false; selection=null; changed();
                }
                status(r.getMessage());
            }
            return;
        }
        if(dragVocalClip!=null && cell!=null){
            VocalClip block=dragVocalClip; dragVocalClip=null;
            dragGhostRow=-1; dragGhostStep=-1;
            int targetRow=cell[0]-musicRowCount();
            int targetStep=Math.max(0,cell[1]-dragVocalGrabOffset);
            double oldStep=block.startStep(project.getStepsPerBar());
            int oldRow=project.getVocalTracks().indexOf(trackForClip(block));
            if(targetRow<0){
                justDraggedVocal=true;
                status("Vocal blocks cannot go on a music row. Drop it on a vocal row.");
                if(patternGridPanel!=null) patternGridPanel.repaint();
                return;
            }
            if(targetRow!=oldRow||targetStep!=(int)Math.round(oldStep)){
                String snap=ProjectIO.INSTANCE.save(project);
                boolean ok;
                if(dragCopy){
                    VocalClip copy=VocalGridRows.INSTANCE.copyBlock(project,block,targetRow,targetStep);
                    ok=copy!=null; if(ok) block=copy;
                } else {
                    ok=VocalGridRows.INSTANCE.moveBlock(project,block,targetRow,targetStep);
                }
                if(ok){
                    pushUndoSnapshot(snap); selVocalClip=block; selTrack=targetRow;
                    vocalRowSelected=true; selStep=targetStep; selection=null; justDraggedVocal=true;
                    changed(); status("Vocal block "+(dragCopy?"copied":"moved")+" to "
                        +project.getVocalTracks().get(targetRow).getName()
                        +" at step "+(targetStep+1)+". Undo (Ctrl+Z) brings it back.");
                }
            }
        }
    }
    VocalTrack trackForClip(VocalClip c){
        for(VocalTrack t:project.getVocalTracks()) if(t.getId()==c.getTrackId()) return t;
        return track();
    }
    void gridClick(MouseEvent e,JPanel grid){
        if(selectMode||e.isShiftDown()||justDraggedVocal||justDraggedBlock){
            justDraggedVocal=false; justDraggedBlock=false; return; }
        int[] cell=gridRowStep(e); if(cell==null) return;
        int r=cell[0], s=cell[1];
        if(r>=musicRowCount()){
            int vr=r-musicRowCount();
            chooseCell(r,s); selection=null;
            VocalClip block=vocalBlockAt(vr,s);
            if(SwingUtilities.isRightMouseButton(e)){
                selTrack=vr; vocalPanelRow=vr; vocalPanelOpen=true; refreshAll();
                status("Full vocal panel for "+project.getVocalTracks().get(vr).getName()+" — live, no Apply.");
                return; }
            if(block!=null){
                selVocalClip=block;
                status("Vocal block chosen: "+block.getFileName().replace(".wav","")+" on "
                    +project.getVocalTracks().get(vr).getName()+" at step "
                    +((int)block.startStep(project.getStepsPerBar())+1)
                    +". Drag it, or click a square and use Move/Copy/Remove/Split/Trim. Right-click adjusts the row.");
            } else {
                status("Vocal row "+project.getVocalTracks().get(vr).getName()+", step "+(s+1)
                    +" chosen. Recording lands here; Paste puts copied blocks here"
                    +(selVocalClip==null?".":"; Move/Copy Block Here puts the chosen block here."));
            }
            refreshAll(); return;
        }
        Pattern pat=pattern();
        selRow=r; selStep=s; vocalRowSelected=false; selection=null;
        Channel c=pat.getChannels().get(r);
        NoteEvent found=null; for(NoteEvent n:c.getNotes()) if(Math.round(n.getStartStep())==s) found=n;
        if(SwingUtilities.isRightMouseButton(e)){ if(found!=null) blockAdjustDialog(r,found); else status("Right-click a filled block to adjust it."); return; }
        pushUndo();
        if(carryBlock!=null && found!=null){ paintCarry(found); changed(); status("Painted "+carrySetting+" onto that block."); return; }
        if(found!=null) c.getNotes().remove(found);
        else { int midi=c.getInstrument().getDefaultMidi();
            c.getNotes().add(new NoteEvent(s,c.getInstrument().getDefaultLengthSteps(),midi,0.9f,-1.0,0,0.0,0f,-1f,1.0,0f,null));
            session.liveNoteOn(c.getInstrument(),midi,0.9f,r); startAudio(); }
        changed();
    }
    // ---------- highlight / copy / paste actions ----------
    void copySelection(){
        if(selection==null){ status("Highlight some rows first: turn on Select Mode and drag across the grid."); return; }
        gridClipboard=GridSelection.INSTANCE.capture(project,selPattern,musicRowCount(),selection);
        status(gridClipboard.isEmpty()?"That highlight has no blocks in it — nothing copied."
            :"Copied "+gridClipboard.describe()+". Click where it should go, then Paste (Ctrl+V), or Paste at Playhead.");
        refreshAll();
    }
    void cutSelection(){
        if(selection==null){ status("Highlight some rows first: turn on Select Mode and drag across the grid."); return; }
        String snap=ProjectIO.INSTANCE.save(project);
        gridClipboard=GridSelection.INSTANCE.cut(project,selPattern,musicRowCount(),selection);
        if(gridClipboard.isEmpty()){ status("That highlight has no blocks in it — nothing cut."); return; }
        pushUndoSnapshot(snap); selVocalClip=null; changed();
        status("Cut "+gridClipboard.describe()+". Paste (Ctrl+V) puts it back; Undo (Ctrl+Z) undoes the cut.");
    }
    void deleteSelectionAction(){
        if(selection==null){ status("Highlight some rows first: turn on Select Mode and drag across the grid."); return; }
        String snap=ProjectIO.INSTANCE.save(project);
        int removed=GridSelection.INSTANCE.deleteSelection(project,selPattern,musicRowCount(),selection);
        if(removed==0){ status("That highlight has no blocks in it — nothing deleted."); return; }
        pushUndoSnapshot(snap); selVocalClip=null; changed();
        status("Deleted "+removed+" highlighted block"+(removed==1?"":"s")+". Undo (Ctrl+Z) brings them back.");
    }
    void duplicateSelectionAction(){
        if(selection==null){ status("Highlight some rows first: turn on Select Mode and drag across the grid."); return; }
        String snap=ProjectIO.INSTANCE.save(project);
        GridPasteResult result=GridSelection.INSTANCE.duplicateSelection(project,selPattern,musicRowCount(),selection);
        if(!result.getSuccess()){ status(result.getMessage()); return; }
        pushUndoSnapshot(snap);
        selection=new GridSelectionRect(selection.getRowStart(),selection.getRowEnd(),
            selection.getStepEnd()+1,selection.getStepEnd()+selection.getStepCount());
        selStep=selection.getStepStart(); changed();
        status("Duplicated right after itself. "+result.getMessage()+" Undo (Ctrl+Z) undoes it.");
    }
    void pasteAt(int row,int step,int repeat){
        if(gridClipboard==null||gridClipboard.isEmpty()){
            status("Nothing copied yet — highlight some blocks and Copy (Ctrl+C) first."); return; }
        String snap=ProjectIO.INSTANCE.save(project);
        GridPasteResult result=GridSelection.INSTANCE.paste(project,selPattern,musicRowCount(),gridClipboard,row,step,repeat);
        if(!result.getSuccess()){ status(result.getMessage()); return; }
        pushUndoSnapshot(snap);
        selection=new GridSelectionRect(row,row+gridClipboard.getRowCount()-1,
            step,step+gridClipboard.getWidthSteps()*repeat-1);
        chooseCell(row,step); selVocalClip=null; changed();
        status(result.getMessage()+" Undo (Ctrl+Z) undoes the paste.");
    }
    void pasteSelectedCell(){
        int row=selection!=null&&gridClipboard!=null&&selection.getRowCount()==gridClipboard.getRowCount()
            &&selection.getStepCount()==gridClipboard.getWidthSteps()
            ?unifiedSelectedRow():unifiedSelectedRow();
        pasteAt(row,selStep,1);
    }
    void pasteAtPlayhead(){
        int step=Math.max(0,(int)Math.floor(session.getPlayheadStep()));
        pasteAt(unifiedSelectedRow(),step,1);
    }
    void pasteRepeatDialog(){
        if(gridClipboard==null||gridClipboard.isEmpty()){
            status("Nothing copied yet — highlight some blocks and Copy (Ctrl+C) first."); return; }
        String n=ask("Paste how many times side by side? (the chorus again and again)","4");
        if(n==null) return;
        try{
            int repeat=Integer.parseInt(n.trim());
            if(repeat<1||repeat>64){ status("Paste repeat needs a number from 1 to 64."); return; }
            pasteAt(unifiedSelectedRow(),selStep,repeat);
        }catch(NumberFormatException ex){ status("Paste repeat needs a number from 1 to 64."); }
    }
    // ---------- vocal block actions ----------
    boolean needVocalBlock(){
        if(selVocalClip==null||!project.getVocalClips().contains(selVocalClip)){
            status("Click a vocal block on the grid first to choose it."); return false; }
        return true;
    }
    void moveBlockHere(){
        if(!needVocalBlock()) return;
        String snap=ProjectIO.INSTANCE.save(project);
        if(VocalGridRows.INSTANCE.moveBlock(project,selVocalClip,selTrack,selStep)){
            pushUndoSnapshot(snap); changed();
            status("Vocal block moved to "+track().getName()+" at step "+(selStep+1)+".");
        } else status("That block cannot go there.");
    }
    void copyBlockHere(){
        if(!needVocalBlock()) return;
        String snap=ProjectIO.INSTANCE.save(project);
        VocalClip copy=VocalGridRows.INSTANCE.copyBlock(project,selVocalClip,selTrack,selStep);
        if(copy!=null){ pushUndoSnapshot(snap); selVocalClip=copy; changed();
            status("Vocal block copied to "+track().getName()+" at step "+(selStep+1)+". The original stays where it was."); }
        else status("That block cannot go there.");
    }
    void removeBlockAction(){
        if(!needVocalBlock()) return;
        if(!confirm("Remove this vocal block ("+selVocalClip.getFileName()+")? The recording stays in My Vocals files; Undo can bring the block back.")) return;
        pushUndo(); VocalGridRows.INSTANCE.removeBlock(project,selVocalClip); selVocalClip=null; changed();
        status("Vocal block removed. Undo (Ctrl+Z) brings it back.");
    }
    void splitBlockHere(){
        if(!needVocalBlock()) return;
        VocalGridRows.INSTANCE.ensureDuration(selVocalClip,
            vocalAudio.getOrDefault(selVocalClip.getFileName(),new float[0]).length,project.getBpm(),trackForClip(selVocalClip).getSpeed());
        double start=selVocalClip.startStep(project.getStepsPerBar());
        double at=(selStep>start&&selStep<start+selVocalClip.getDurationSteps())
            ?selStep:start+selVocalClip.getDurationSteps()/2.0;
        String snap=ProjectIO.INSTANCE.save(project);
        VocalClip second=VocalGridRows.INSTANCE.splitBlock(project,selVocalClip,at);
        if(second==null){ status("That block cannot split there — click a square inside it first."); return; }
        pushUndoSnapshot(snap); selVocalClip=second; selStep=(int)Math.round(at); changed();
        status("Vocal block split at step "+((int)Math.round(at)+1)+". Both pieces play their own part of the take; move either one.");
    }
    void trimBlockAction(int deltaStart,int deltaDuration){
        if(!needVocalBlock()) return;
        VocalGridRows.INSTANCE.ensureDuration(selVocalClip,
            vocalAudio.getOrDefault(selVocalClip.getFileName(),new float[0]).length,project.getBpm(),trackForClip(selVocalClip).getSpeed());
        double start=selVocalClip.startStep(project.getStepsPerBar());
        // Trimming the start keeps the END square where it is:
        // start later = shorter piece, start earlier (bringing
        // trimmed voice back) = longer piece. Trimming the end
        // only changes the length.
        double newDuration=selVocalClip.getDurationSteps()-deltaStart+deltaDuration;
        double stepSec=VocalGridRows.INSTANCE.secondsPerStep(project.getBpm())
            *Math.max(0.5,Math.min(1.5,trackForClip(selVocalClip).getSpeed()));
        if(newDuration<1){
            status("That piece is already as short as it can trim. Nothing changed."); return; }
        if(deltaStart<0&&selVocalClip.getTrimStartSec()<stepSec-1e-9){
            status("That is the very start of the recording — there is no earlier voice to bring back. Nothing changed."); return; }
        float[] whole=vocalAudio.get(selVocalClip.getFileName());
        double effectiveTrimEnd=selVocalClip.getTrimEndSec()>selVocalClip.getTrimStartSec()
            ?selVocalClip.getTrimEndSec()
            :(whole!=null?whole.length/48000.0:0);
        if(deltaDuration>0&&whole!=null
                &&effectiveTrimEnd>=whole.length/48000.0-stepSec+1e-9){
            status("That is the very end of the recording — there is no later voice to bring back. Nothing changed."); return; }
        String snap=ProjectIO.INSTANCE.save(project);
        boolean ok=VocalGridRows.INSTANCE.trimBlock(project,selVocalClip,
            start+deltaStart,newDuration);
        if(!ok){ status("That trim cannot go any further."); return; }
        pushUndoSnapshot(snap); selStep=(int)Math.round(selVocalClip.startStep(project.getStepsPerBar())); changed();
        status("Vocal block trimmed: starts step "+(selStep+1)+", "+Math.round(selVocalClip.getDurationSteps())+" steps long. The recording itself is untouched.");
    }
    void removeVocalRow(int idx){
        VocalGridRows.INSTANCE.ensure(project);
        if(idx<0||idx>=project.getVocalTracks().size()) return;
        VocalTrack t=project.getVocalTracks().get(idx);
        if(!VocalGridRows.INSTANCE.canRemove(project,idx)){
            status("The 3 starting vocal rows stay, so there is always somewhere to record. Remove the blocks on "+t.getName()+" instead, or add a row first and remove that one.");
            return;
        }
        int blocks=TrackMix.INSTANCE.takesOn(project,t.getId()).size();
        if(!confirm("Remove vocal row "+t.getName()+" and its "+blocks+" block"+(blocks==1?"":"s")+"? Undo can bring them back.")) return;
        pushUndo();
        if(VocalGridRows.INSTANCE.removeRow(project,idx)){
            selTrack=Math.max(0,Math.min(selTrack,project.getVocalTracks().size()-1));
            if(selVocalClip!=null&&!project.getVocalClips().contains(selVocalClip)) selVocalClip=null;
            changed(); status("Vocal row removed — "+project.getVocalTracks().size()+" vocal rows left.");
        }
    }
    void paintCarry(NoteEvent target){
        if(carryBlock==null) return;
        switch(carrySetting){
            case "Pitch only"->target.setBlockPitch(carryBlock.getBlockPitch());
            case "Tone only"->target.setBlockTone(carryBlock.getBlockTone());
            case "Distortion only"->{target.setBlockDistortion(carryBlock.getBlockDistortion()); target.setBlockDistortionType(carryBlock.getBlockDistortionType());}
            case "Length only"->target.setBlockLength(carryBlock.getBlockLength());
            case "Pan only"->target.setBlockPan(carryBlock.getBlockPan());
            case "Volume only"->target.setVelocity(carryBlock.getVelocity());
            default->{target.setBlockPitch(carryBlock.getBlockPitch()); target.setBlockTone(carryBlock.getBlockTone());
                target.setBlockDistortion(carryBlock.getBlockDistortion()); target.setBlockDistortionType(carryBlock.getBlockDistortionType());
                target.setBlockLength(carryBlock.getBlockLength()); target.setBlockPan(carryBlock.getBlockPan()); target.setVelocity(carryBlock.getVelocity()); target.setHeldTone(carryBlock.getHeldTone());}
        }
    }
    /** Open the Held Tone panel for a music row: the block at the
     *  chosen square, else the row's first held block, else its first
     *  block, else a fresh long block at the chosen square. */
    void openHeldPanel(int row){
        Channel c=pattern().getChannels().get(row);
        NoteEvent found=null;
        for(NoteEvent n:c.getNotes()) if(Math.round(n.getStartStep())==selStep){found=n;break;}
        if(found==null) for(NoteEvent n:c.getNotes())
            if(n.getHeldTone()!=null&&n.getHeldTone().getEnabled()){found=n;break;}
        if(found==null && !c.getNotes().isEmpty()) found=c.getNotes().get(0);
        pushUndo();
        if(found==null){
            found=new NoteEvent(selStep,16,c.getInstrument().getDefaultMidi(),0.9f);
            c.getNotes().add(found);
        }
        if(found.getHeldTone()==null){
            if(found.getLengthSteps()<4) found.setLengthSteps(16);
            found.setHeldTone(new HeldToneSpec());
        }
        heldRow=row; heldNote=found; heldPanelOpen=true;
        changed();
        status("〰 "+HeldTone.INSTANCE.describe(found)+" Every knob below is heard live while it plays.");
    }
    void heldSpec(java.util.function.Function<HeldToneSpec,HeldToneSpec> f){
        if(heldNote==null||heldNote.getHeldTone()==null) return;
        heldNote.setHeldTone(f.apply(heldNote.getHeldTone()));
        autosave();
        if(patternGridPanel!=null) patternGridPanel.repaint();
    }
    /** Held Tone / Long Tone panel under the grid: every parameter
     *  its own control, all heard live, no Apply. */
    JPanel heldTonePanel(){
        Channel c=pattern().getChannels().get(Math.min(heldRow,pattern().getChannels().size()-1));
        NoteEvent n=heldNote;
        HeldToneSpec spec=n.getHeldTone()==null?new HeldToneSpec():n.getHeldTone();
        JPanel p=section("〰 Held Tone / Long Tone — "+c.displayName()
            +" block at step "+((int)Math.round(n.getStartStep())+1)
            +" (one tone held constant, pitch bending — drag/copy/paste carries it)");
        p.add(lab(HeldTone.INSTANCE.describe(n)
            +" Length is in blocks (grid squares). Pitch is semitones from the block note. Changes are heard right away, even mid-tone."));
        // Presets
        JPanel presets=flow(lab("Presets:"));
        for(HeldTone.Preset preset:HeldTone.INSTANCE.getPRESETS()){
            presets.add(smallBtn(preset.getName(),e->{pushUndo();
                n.setLengthSteps(preset.getLengthSteps());
                n.setHeldTone(preset.getSpec());
                changed(); status(preset.getName()+": "+preset.getPlainWords()+" Every knob below still changes it your way.");}));
        }
        p.add(presets);
        // On/off + sound choice (row sound or any of the 260 synth sounds)
        java.util.List<String> sounds=new ArrayList<>();
        sounds.add("Row sound ("+c.displayName()+")");
        for(SynthPatch patch:SynthPresets.INSTANCE.getALL()){
            if(heldSoundSearch.isBlank()
                || patch.getName().toLowerCase().contains(heldSoundSearch.toLowerCase())
                || patch.getCategory().toLowerCase().contains(heldSoundSearch.toLowerCase()))
                sounds.add(patch.getName()+"  ("+patch.getCategory()+")");
        }
        int soundSel=0;
        for(int i=1;i<sounds.size();i++)
            if(sounds.get(i).startsWith(spec.getSynthSound()+"  (")) soundSel=i;
        JTextField search=new JTextField(heldSoundSearch,14);
        search.setFont(new Font("SansSerif",Font.PLAIN,14));
        p.add(flow(
            tog("Held Tone ON",spec.getEnabled(),on->{heldSpec(sp->HeldTone.INSTANCE.withEnabled(sp,on));
                status(on?"Held tone on — one constant tone for "+(int)n.getLengthSteps()+" blocks.":"Held tone off — block plays normally again."); refreshAll();}),
            lab("Sound (row sound or 260 synth sounds):"),
            combo(sounds.toArray(new String[0]),soundSel,i->{
                String pick=i==0?"":sounds.get(i).substring(0,sounds.get(i).lastIndexOf("  ("));
                heldSpec(sp->HeldTone.INSTANCE.withSound(sp,pick));
                status(pick.isBlank()?"Held tone uses the row sound — Shape Sound still shapes it."
                    :"Held tone sound: "+pick+"."); refreshAll();}),
            lab("Search sounds:"),search,
            smallBtn("Search",e->{heldSoundSearch=search.getText().trim(); refreshAll();}),
            smallBtn("Show All 260",e->{heldSoundSearch=""; refreshAll();})));
        // Length in blocks + quick lengths
        JPanel lenRow=flow(lab("Length (blocks/squares held):"),
            spinnerStep((int)Math.round(n.getLengthSteps()),v->{
                n.setLengthSteps(Math.max(1,Math.min(1024,v))); autosave();
                if(patternGridPanel!=null) patternGridPanel.repaint();}));
        for(int q:new int[]{4,8,16,32,64,128}){
            final int blocks=q;
            lenRow.add(smallBtn(blocks+" blocks",e->{pushUndo(); n.setLengthSteps(blocks); changed();
                status("Held tone length: "+blocks+" blocks, constant the whole way.");}));
        }
        p.add(lenRow);
        // Pitch bend: start, end, shape, amount — each its own control
        p.add(flow(lab("Bend shape:"),
            combo(Arrays.stream(HeldBendShape.values()).map(HeldBendShape::getDisplayName).toArray(String[]::new),
                spec.getShape().ordinal(),i->{heldSpec(sp->HeldTone.INSTANCE.withShape(sp,HeldBendShape.values()[i]));
                    status("Bend shape: "+HeldBendShape.values()[i].getDisplayName()+"."); refreshAll();}),
            lab("Dip/Rise-Fall use Bend Amount as the dip/climb in the middle; Straight/Curve amount moves the end pitch.")));
        p.add(sliderRow("Start pitch (semitones)",-24,24,spec.getStartSemitones(),
            v->heldSpec(sp->HeldTone.INSTANCE.withStart(sp,v))));
        p.add(sliderRow("End pitch (semitones)",-24,24,spec.getEndSemitones(),
            v->heldSpec(sp->HeldTone.INSTANCE.withEnd(sp,v))));
        p.add(sliderRow("Bend amount (semitones)",-24,24,HeldTone.INSTANCE.amountShown(spec),
            v->heldSpec(sp->HeldTone.INSTANCE.withAmount(sp,v))));
        p.add(sliderRow("Glide time (seconds)",0,4,spec.getGlideSec(),
            v->heldSpec(sp->HeldTone.INSTANCE.withGlide(sp,v))));
        // Envelope: attack, constant held level, release
        p.add(sliderRow("Attack / fade-in (seconds)",0.001,8,spec.getAttackSec(),
            v->heldSpec(sp->HeldTone.INSTANCE.withAttack(sp,v))));
        p.add(sliderRow("Held level (constant)",0,1,spec.getSustainLevel(),
            v->heldSpec(sp->HeldTone.INSTANCE.withSustain(sp,(float)v))));
        p.add(sliderRow("Release / fade-out (seconds)",0.01,8,spec.getReleaseSec(),
            v->heldSpec(sp->HeldTone.INSTANCE.withRelease(sp,v))));
        p.add(sliderRow("Block volume",0,1,n.getVelocity(),v->{n.setVelocity((float)v); autosave();}));
        p.add(sliderRow("Block note pitch (MIDI)",12,108,n.getMidi(),v->{n.setMidi((int)Math.round(v)); autosave();}));
        p.add(flow(
            btn("▶ Preview Held Tone",e->{
                double gateSec=n.getLengthSteps()*60.0/project.getBpm()/4.0;
                float[] audio=HeldTone.INSTANCE.renderTone(c,n,gateSec,project.getBpm(),null,60,true);
                session.queueSynthBuffer(audio,false); startAudio();
                status("Previewing: "+HeldTone.INSTANCE.describe(n));}),
            btn("■ Stop Preview",e->{session.stopSynthPlaybacks(); status("Preview stopped.");}),
            btn("Remove Held Tone (block stays)",e->{pushUndo(); n.setHeldTone(null); heldPanelOpen=false; changed();
                status("Held tone removed — the block plays normally again.");}),
            btn("Close Panel",e->{heldPanelOpen=false; refreshAll();})));
        p.add(lab("Section Loop: a held tone ends cleanly at the loop boundary and starts again from its block inside the loop — it never stacks up. Export WAV/stems keep the exact held sound; MIDI export writes the bend as pitch-bend events."));
        return p;
    }
    void blockAdjustDialog(int row,NoteEvent n){
        JPanel p=vbox(); p.add(head("Adjust this block — "+pattern().getChannels().get(row).displayName()));
        p.add(lab("These tweaks are only for this block (★). The main sound and other blocks do not change."));
        p.add(sliderRow("Volume",0,1,n.getVelocity(),v->n.setVelocity((float)v)));
        p.add(sliderRow("Note pitch (MIDI)",12,108,n.getMidi(),v->n.setMidi((int)Math.round(v))));
        p.add(sliderRow("Block length (steps)",0.25,64,n.getLengthSteps(),v->n.setLengthSteps(v)));
        p.add(sliderRow("Pitch (semitones)",-24,24,n.getBlockPitch(),v->n.setBlockPitch(v)));
        p.add(sliderRow("Tone (dark–bright)",-1,1,n.getBlockTone(),v->n.setBlockTone((float)v)));
        p.add(sliderRow("Distortion (-1 = main)",-1,1,n.getBlockDistortion(),v->n.setBlockDistortion((float)v)));
        p.add(flow(lab("Distortion kind:"),combo(Arrays.stream(DistortionType.values()).map(DistortionType::getDisplayName).toArray(String[]::new),
            n.getBlockDistortionType()==null?0:n.getBlockDistortionType().ordinal(),i->n.setBlockDistortionType(DistortionType.values()[i]))));
        p.add(sliderRow("Length ×",0.1,4,n.getBlockLength(),v->n.setBlockLength(v)));
        p.add(sliderRow("Pan",-1,1,n.getBlockPan(),v->n.setBlockPan((float)v)));
        p.add(flow(btn("Copy This Block Sound",e->{blockClipboard=n.copy(n.getStartStep(),n.getLengthSteps(),n.getMidi(),n.getVelocity(),n.getSampleOffsetSec(),n.getLayerId(),n.getBlockPitch(),n.getBlockTone(),n.getBlockDistortion(),n.getBlockLength(),n.getBlockPan(),n.getBlockDistortionType(),n.getHeldTone()); status("Block sound copied.");}),
            btn("Paste Block Sound",e->{if(blockClipboard!=null){carryBlock=blockClipboard; carrySetting="Whole block sound"; paintCarry(n); changed();}}),
            btn("Reset This Block",e->{pushUndo(); n.clearBlockAdjustments(); changed();}),
            btn("Carry / Paint This Sound…",e->{carryBlock=n; String[] opts={"Whole block sound","Pitch only","Tone only","Distortion only","Length only","Pan only","Volume only"};
                String pick=(String)JOptionPane.showInputDialog(frame,"Paint which setting onto blocks you click?","Carry a sound",JOptionPane.PLAIN_MESSAGE,null,opts,opts[0]);
                if(pick!=null){carrySetting=pick; status("Carry ON: click blocks to paint "+pick+". Right-click a block and choose Stop Carry to end.");}}),
            btn("Stop Carry",e->{carryBlock=null; status("Carry off.");}),
            btn("〰 Held Tone / Long Tone…",e->{heldRow=row; heldNote=n;
                if(n.getHeldTone()==null){pushUndo(); n.setHeldTone(new HeldToneSpec());}
                heldPanelOpen=true; status(HeldTone.INSTANCE.describe(n));})));
        JOptionPane.showMessageDialog(frame,scroll(p),"Block Adjust",JOptionPane.PLAIN_MESSAGE); changed();
    }
    void stepInputDialog(){
        JPanel p=vbox(); p.add(head("Step Input — keys fill blocks"));
        p.add(tog("Step Input ON",stepInputOn,on->{stepInputOn=on; stepInput.setChannelIndex(selRow); status(on?"Step Input ON: play keys, blocks fill in and advance.":"Step Input off."); refreshAll();}));
        p.add(flow(lab("Mode:"),combo(Arrays.stream(StepInputMode.values()).map(StepInputMode::getDisplayName).toArray(String[]::new),stepInput.getMode().ordinal(),i->stepInput.setMode(StepInputMode.values()[i]))));
        p.add(flow(btn("◀ Back",e->{stepInput.back(pattern()); refreshAll();}),
            btn("Rest (skip step)",e->{stepInput.rest(pattern()); refreshAll();}),
            btn("Erase Selected",e->{pushUndo(); stepInput.eraseSelected(pattern()); changed();}),
            btn("Erase Row",e->{pushUndo(); stepInput.eraseRow(pattern()); changed();}),
            btn("Erase Column",e->{pushUndo(); stepInput.eraseColumn(pattern()); changed();}),
            btn("Fill Row",e->{pushUndo(); stepInput.fillRow(pattern(),channel().getInstrument().getDefaultMidi(),0.9f); changed();}),
            btn("Fill Column",e->{pushUndo(); stepInput.fillColumn(pattern(),channel().getInstrument().getDefaultMidi(),0.9f); changed();})));
        JOptionPane.showMessageDialog(frame,p,"Step Input",JOptionPane.PLAIN_MESSAGE); refreshAll();
    }
    void layersDialog(){
        JPanel p=vbox(); p.add(head("Layers / Overdub"));
        p.add(lab("Record passes over the loop. Each pass is its own layer — mute, solo, or undo a pass without touching the rest."));
        for(BeatboxLayer l:project.getBeatboxLayers()){
            p.add(flow(lab(l.getName()+" ("+Overdub.INSTANCE.layerNoteCount(project,l.getId())+" notes)"),
                tog("Mute",l.getMute(),on->{l.setMute(on); autosave();}),
                tog("Solo",l.getSolo(),on->{l.setSolo(on); autosave();}),
                btn("Remove Layer",e->{pushUndo(); Overdub.INSTANCE.removeLayer(project,l.getId()); changed();})));
        }
        p.add(flow(btn("Undo Last Pass",e->{pushUndo(); String n=Overdub.INSTANCE.undoLastPass(project); changed(); status(n==null?"No pass to undo.":"Undid pass: "+n);}),
            btn("Undo Last Beatbox",e->{pushUndo(); String n=Overdub.INSTANCE.undoLastPass(project); changed(); status(n==null?"Nothing to undo.":"Undid: "+n);})));
        JOptionPane.showMessageDialog(frame,scroll(p),"Layers / Overdub",JOptionPane.PLAIN_MESSAGE); refreshAll();
    }
    void chordDialog(){
        String[] chords=StudioTools.INSTANCE.getCHORDS().keySet().toArray(new String[0]);
        String pick=(String)JOptionPane.showInputDialog(frame,"Chord to stamp at step 1 of "+channel().displayName(),"Chord Stamp",JOptionPane.PLAIN_MESSAGE,null,chords,chords[0]);
        if(pick==null) return; pushUndo();
        int n=StudioTools.INSTANCE.chordStamp(pattern(),selRow,0,60,StudioTools.INSTANCE.getCHORDS().get(pick),0.85f);
        changed(); status("Stamped "+pick+" ("+n+" notes).");
    }
    void arpDialog(){
        String[] modes={"Up","Down","Up-Down","Random"};
        String pick=(String)JOptionPane.showInputDialog(frame,"Arp pattern over one bar of "+channel().displayName(),"Arpeggiator",JOptionPane.PLAIN_MESSAGE,null,modes,modes[0]);
        if(pick==null) return; pushUndo();
        int n=StudioTools.INSTANCE.arpeggiate(pattern(),selRow,List.of(60,63,67,72),pick.toLowerCase(),1.0,16);
        changed(); status("Arp written ("+n+" notes).");
    }
    void fillDialog(){
        JPanel p=flow(btn("Add Fill (end of pattern)",e->{pushUndo(); int n=StudioTools.INSTANCE.addFill(pattern(),selRow,2); changed(); status("Fill added ("+n+" hits).");}),
            btn("Make Roll (last step)",e->{pushUndo(); int n=StudioTools.INSTANCE.makeRoll(pattern(),selRow,pattern().getLengthSteps()-1,4); changed(); status("Roll added ("+n+" hits).");}));
        JOptionPane.showMessageDialog(frame,p,"Fill / Roll",JOptionPane.PLAIN_MESSAGE);
    }
    void velocityDialog(){
        JPanel p=vbox(); double[] from={0.4},to={1.0};
        p.add(sliderRow("Start volume",0,1,0.4,v->from[0]=v)); p.add(sliderRow("End volume",0,1,1.0,v->to[0]=v));
        p.add(btn("Paint Velocity Across Row",e->{pushUndo(); int n=StudioTools.INSTANCE.velocityPaint(pattern(),selRow,0,pattern().getLengthSteps()-1,(float)from[0],(float)to[0]); changed(); status("Velocity painted on "+n+" notes.");}));
        JOptionPane.showMessageDialog(frame,p,"Velocity Paint",JOptionPane.PLAIN_MESSAGE);
    }
    void addRowDialog(){ instrumentPicker(-1,true); }
    void instrumentPicker(int row,boolean add){
        JPanel p=vbox(); p.add(head(add?"Add a channel — tap a sound to add it. Add as many rows as you want, there is no limit.":"Choose the sound for "+channel().displayName()+" (notes stay the same)"));
        JTextField search=new JTextField(28); p.add(flow(lab("Search sounds:"),search));
        JPanel list=vbox(); JScrollPane sp=scroll(list); sp.setPreferredSize(new Dimension(760,520)); p.add(sp);
        Runnable fill=()->{ list.removeAll(); String q=search.getText().toLowerCase();
            for(InstrumentCategory cat:InstrumentCategory.values()){
                boolean any=false; for(InstrumentId id:InstrumentId.values()) if(id.getCategory()==cat && id.getDisplayName().toLowerCase().contains(q)) any=true;
                if(!any) continue; list.add(head(cat.getDisplayName()));
                JPanel grid=new JPanel(new GridLayout(0,3,6,6)); grid.setBackground(bg);
                for(InstrumentId id:InstrumentId.values()) if(id.getCategory()==cat && id.getDisplayName().toLowerCase().contains(q)){
                    grid.add(btn(id.getDisplayName(),e->{ pushUndo();
                        if(add){ Rows.INSTANCE.addRow(project,id);
                            selRow=pattern().getChannels().size()-1; }
                        else { for(Pattern pp:project.getPatterns()) if(row<pp.getChannels().size()) pp.getChannels().get(row).setInstrument(id); selRow=row; }
                        session.liveNoteOn(id,id.getDefaultMidi(),0.9f,selRow); startAudio(); changed();
                        if(add){ String w=Rows.INSTANCE.cpuWarning(pattern().getChannels().size());
                            status(id.getDisplayName()+" row added — "+pattern().getChannels().size()+" rows now, no limit."+(w==null?"":" "+w)); }
                        else status(id.getDisplayName()+" chosen. Notes did not change."); }));
                }
                list.add(grid);
            }
            list.revalidate(); list.repaint(); };
        search.getDocument().addDocumentListener(new javax.swing.event.DocumentListener(){
            public void insertUpdate(javax.swing.event.DocumentEvent e){fill.run();}
            public void removeUpdate(javax.swing.event.DocumentEvent e){fill.run();}
            public void changedUpdate(javax.swing.event.DocumentEvent e){fill.run();}});
        fill.run();
        JOptionPane.showMessageDialog(frame,p,add?"Add Channel — no limit":"Sound",JOptionPane.PLAIN_MESSAGE);
    }
    // ---------- Keys / Piano Roll / Playlist ----------
    JPanel keysPanel(int height){
        JPanel keys=new JPanel(){ protected void paintComponent(Graphics g){super.paintComponent(g); paintKeys(g,getWidth(),getHeight());} };
        keys.setPreferredSize(new Dimension(keysWidth(),height)); keys.setBackground(Color.BLACK);
        keys.setMaximumSize(new Dimension(keysWidth(),height));
        // Press, slide across keys, release (v3.36): dragging
        // plays each key it crosses, like sliding a finger.
        final int[] mouseKey={-1};
        MouseAdapter keyMouse=new MouseAdapter(){
            public void mousePressed(MouseEvent e){
                int m=keyAt(e.getX(),e.getY(),keys.getWidth(),keys.getHeight());
                if(m>=0){ mouseKey[0]=m;
                    noteOn(m,0.55f+0.45f*e.getY()/Math.max(1,keys.getHeight())); } }
            public void mouseDragged(MouseEvent e){
                int m=keyAt(e.getX(),e.getY(),keys.getWidth(),keys.getHeight());
                if(m>=0&&m!=mouseKey[0]){
                    if(mouseKey[0]>=0) noteOff(mouseKey[0]);
                    mouseKey[0]=m;
                    noteOn(m,0.55f+0.45f*e.getY()/Math.max(1,keys.getHeight())); } }
            public void mouseReleased(MouseEvent e){
                if(mouseKey[0]>=0){ noteOff(mouseKey[0]); mouseKey[0]=-1; } }
        };
        keys.addMouseListener(keyMouse);
        keys.addMouseMotionListener(keyMouse);
        return keys;
    }
    int baseMidi(){ return 12*(octave+1); }
    int keyAt(int x,int y,int w,int h){
        int kw=Math.max(20,w/visibleWhites);
        if(y<h*0.55){ for(int i=0;i<BLACK.length();i++){ if(BLACK_OFF[i]<0||i>=visibleWhites)continue;
            int bx=(i+1)*kw-kw/3; if(x>=bx&&x<bx+kw*2/3) return baseMidi()+BLACK_OFF[i]; } }
        int wi=Math.min(visibleWhites-1,Math.max(0,x/kw));
        int[] offs={0,2,4,5,7,9,11}; return baseMidi()+offs[wi%7]+12*(wi/7);
    }
    void paintKeys(Graphics g,int w,int h){
        int kw=Math.max(20,w/visibleWhites); int[] offs={0,2,4,5,7,9,11};
        // Note names are the big readable label (Bunny, Dec 20
        // 2026): white keys C D E F G A B with the octave number
        // on every C (C4), black keys their sharp (C# D# F# G#
        // A#) small in white. The computer-keyboard letter stays
        // as a smaller label above the note name. Labels are
        // centred and sized to the key, so none is cropped.
        int whiteFont=Math.max(12,Math.min(19,kw/4));
        int blackFont=Math.max(10,Math.min(14,kw/5));
        for(int i=0;i<visibleWhites;i++){ g.setColor(Color.WHITE); g.fillRect(i*kw,0,kw-2,h);
            g.setColor(Color.BLACK); g.drawRect(i*kw,0,kw-2,h-1);
            if(showLabels){
                int midi=baseMidi()+offs[i%7]+12*(i/7);
                String name=whiteKeyLabel(midi);
                g.setFont(new Font("SansSerif",Font.BOLD,whiteFont));
                int tw=g.getFontMetrics().stringWidth(name);
                g.drawString(name,i*kw+(kw-2-tw)/2,h-10);
                if(i<WHITE.length()){
                    String letter=String.valueOf(Character.toUpperCase(WHITE.charAt(i)));
                    g.setColor(new Color(110,110,120));
                    g.setFont(new Font("SansSerif",Font.BOLD,12));
                    int lw=g.getFontMetrics().stringWidth(letter);
                    g.drawString(letter,i*kw+(kw-2-lw)/2,h-10-whiteFont-4);
                    g.setColor(Color.BLACK);
                }
            } }
        int bh=(int)(h*0.55);
        for(int i=0;i<BLACK.length()&&i<visibleWhites;i++){ if(BLACK_OFF[i]<0)continue; int bx=(i+1)*kw-kw/3;
            int bw=kw*2/3;
            g.setColor(Color.BLACK); g.fillRect(bx,0,bw,bh); g.setColor(Color.WHITE);
            if(showLabels){
                String name=blackKeyLabel(baseMidi()+BLACK_OFF[i]);
                g.setFont(new Font("SansSerif",Font.BOLD,blackFont));
                int tw=g.getFontMetrics().stringWidth(name);
                g.drawString(name,bx+(bw-tw)/2,bh-8);
                String letter=String.valueOf(Character.toUpperCase(BLACK.charAt(i)));
                g.setColor(new Color(170,170,180));
                g.setFont(new Font("SansSerif",Font.BOLD,11));
                int lw=g.getFontMetrics().stringWidth(letter);
                g.drawString(letter,bx+(bw-lw)/2,bh-8-blackFont-3);
            } }
    }
    /** Full note name for a MIDI note: 60 -> "C4", 61 -> "C#4". */
    public static String noteName(int m){ String[] n={"C","C#","D","D#","E","F","F#","G","G#","A","A#","B"}; return n[Math.floorMod(m,12)]+(Math.floorDiv(m,12)-1); }
    /** White-key label: the letter, with the octave on C only. */
    public static String whiteKeyLabel(int m){
        String n=noteName(m);
        return n.startsWith("C")&&!n.startsWith("C#") ? n : n.replaceAll("[0-9-]*$","");
    }
    /** Black-key label: the sharp, small, no octave number. */
    public static String blackKeyLabel(int m){
        return noteName(m).replaceAll("[0-9-]*$","");
    }
    JPanel keysSynthSwitch(){
        JPanel p=flow(lab("Computer keyboard plays:"),
            tog("Keys",!synthTarget,on->{synthTarget=!on; refreshAll();
                status(on?"Keys: computer keyboard plays the chosen row.":"Synth: computer keyboard plays the synth.");}),
            tog("Synth",synthTarget,on->{synthTarget=on; refreshAll();
                status(on?"Synth: computer keyboard plays "+synthPatch.getName()+".":"Keys: computer keyboard plays the chosen row.");}),
            lab(synthTarget?("Synth sound: "+synthPatch.getName()):("Row: "+channel().displayName())));
        return p;
    }
    JPanel keysTab(){
        JPanel root=vbox(); root.add(head("Keys — playing "+channel().displayName()));
        root.add(keysSynthSwitch());
        root.add(recordKeysBar());
        root.add(flow(btn("Octave − (Z)",e->{octave=Math.max(1,octave-1); refreshAll();}),
            lab("Octave "+octave), btn("Octave + (X)",e->{octave=Math.min(7,octave+1); refreshAll();}),
            lab("Key size:"), combo(new String[]{"Widest keys (7 white)","Wide keys (11 white)","More keys (15 white)","Most keys (22 white)"},
                visibleWhites==7?0:visibleWhites==11?1:visibleWhites==15?2:3,i->{visibleWhites=new int[]{7,11,15,22}[i]; refreshAll();}),
            lab("Key height:"), combo(new String[]{"Short","Medium","Tall","Full"},keyHeight==130?0:keyHeight==190?1:keyHeight==260?2:3,
                i->{keyHeight=new int[]{130,190,260,360}[i]; refreshAll();}),
            tog("Sustain",sustainOn,on->{sustainOn=on; if(!on){for(int m:sustained)session.liveNoteOff(channel().getInstrument(),m); sustained.clear();}}),
            tog("Scale lock",scaleLock,on->scaleLock=on),
            lab("Root:"), combo(new String[]{"C","C#","D","D#","E","F","F#","G","G#","A","A#","B"},rootPc,i->rootPc=i),
            lab("Scale:"), combo(new String[]{"Minor","Major","Harmonic Minor","Dorian","Phrygian","Pentatonic Minor"},0,i->scaleName=new String[]{"Minor","Major","Harmonic Minor","Dorian","Phrygian","Pentatonic Minor"}[i]),
            tog("Key labels",showLabels,on->{showLabels=on; refreshAll();})));
        root.add(flow(lab("Row the keys play:")));
        JPanel rowBtns=flow(); for(int i=0;i<pattern().getChannels().size();i++){ final int idx=i;
            rowBtns.add(btn((i==selRow?"▶ ":"")+(i+1)+". "+pattern().getChannels().get(i).displayName(),e->{selRow=idx; refreshAll();})); }
        root.add(rowBtns);
        root.add(keysPanel(keyHeight));
        root.add(lab("Computer keyboard: A S D F G H J K L ; ' are the white keys, Q W E R T Y U I O P are the black keys, Z/X shift octave. Labels are on the keys. Touch higher on a key = softer, lower = louder."));
        root.add(flow(btn("🎹 Make Music Over Vocal",e->makeMusicOverVocal()),
            btn("Step Input — keys fill blocks",e->stepInputDialog()),
            btn("Performance Pads",e->performancePads())));
        return root;
    }
    void makeMusicOverVocal(){
        JPanel p=flow(btn("Play Vocal + Keys (record keys over it)",e->{playPattern(true); tabs.setSelectedIndex(1); startSimpleRecord();}),
            btn("Play Vocal + Grid (build beat under it)",e->{playPattern(true); tabs.setSelectedIndex(0);}));
        JOptionPane.showMessageDialog(frame,p,"Make Music Over Vocal",JOptionPane.PLAIN_MESSAGE);
    }
    void performancePads(){
        JPanel p=new JPanel(new GridLayout(0,4,8,8)); p.setBackground(bg);
        for(int i=0;i<pattern().getChannels().size();i++){ Channel c=pattern().getChannels().get(i); final int idx=i;
            JButton b=btn(c.displayName(),e->{selRow=idx; noteOn(c.getInstrument().getDefaultMidi(),0.95f);});
            b.setPreferredSize(new Dimension(180,90)); p.add(b); }
        JOptionPane.showMessageDialog(frame,scroll(p),"Performance Pads — tap to play",JOptionPane.PLAIN_MESSAGE);
    }
    JPanel pianoTab(){
        JPanel root=vbox(); root.add(head("Piano Roll — "+channel().displayName()));
        root.add(flow(lab("Note length:"),combo(new String[]{"1 step","2 steps","4 steps","8 steps","16 steps"},pianoLen==1?0:pianoLen==2?1:pianoLen==4?2:pianoLen==8?3:4,
                i->pianoLen=new int[]{1,2,4,8,16}[i]),
            btn("Higher Notes ▲",e->{pianoTop=Math.min(108,pianoTop+12); refreshAll();}),
            btn("Lower Notes ▼",e->{pianoTop=Math.max(36,pianoTop-12); refreshAll();}),
            btn("▶ Hear This Row",e->{session.setSoloChannelIndex(selRow); playPattern(false);}),
            btn("Hear Everything",e->{session.setSoloChannelIndex(null); playPattern(true);}),
            btn("Clear Row",e->{if(confirm("Clear this row?")){pushUndo(); channel().getNotes().clear(); changed();}})));
        JPanel roll=new JPanel(){ protected void paintComponent(Graphics g){super.paintComponent(g); paintRoll(g);} };
        roll.setBackground(new Color(22,16,32)); roll.setPreferredSize(new Dimension(60+GridLength.INSTANCE.columnsShown(pattern().getLengthSteps())*ROLL_CELL_W,640));
        roll.addMouseListener(new MouseAdapter(){ public void mouseClicked(MouseEvent e){ rollClick(e); }});
        root.add(scroll(roll));
        root.add(lab("Click to add a note, click a note to remove it. Right-click a note to adjust just that note. Notes from every row show faint; the chosen row is bright."));
        return root;
    }
    void paintRoll(Graphics g){
        int loop=pattern().getLengthSteps(), steps=GridLength.INSTANCE.columnsShown(loop), cw=ROLL_CELL_W, rh=26, rows=25;
        for(int r=0;r<rows;r++){ int midi=pianoTop-r; boolean black=new boolean[]{false,true,false,true,false,false,true,false,true,false,true,false}[Math.floorMod(midi,12)];
            g.setColor(black?new Color(28,20,40):new Color(36,26,52)); g.fillRect(60,r*rh,steps*cw,rh-1);
            g.setColor(fg); g.setFont(new Font("SansSerif",Font.PLAIN,12)); g.drawString(noteName(midi),8,r*rh+17); }
        for(int ci=0;ci<pattern().getChannels().size();ci++){ Channel c=pattern().getChannels().get(ci);
            for(NoteEvent n:c.getNotes()){ int r=pianoTop-n.getMidi(); if(r<0||r>=rows)continue;
                g.setColor(ci==selRow?accent:new Color(120,100,150));
                g.fillRoundRect(60+(int)(n.getStartStep()*cw)+1,r*rh+3,Math.max(8,(int)(n.getLengthSteps()*cw)-2),rh-6,5,5); } }
        g.setColor(new Color(255,60,80)); g.fillRect(60+loop*cw-1,0,3,rows*rh);
        if(transportPlaying){ try{ int s=Math.min(loop-1,(int)Math.floor(session.getPlayheadStep())); g.setColor(new Color(120,255,180)); g.fillRect(60+s*cw,0,2,rows*rh); }catch(Throwable ignored){ /* A playhead hiccup must never crash the app. */ } }
    }
    void rollClick(MouseEvent e){
        int steps=GridLength.INSTANCE.columnsShown(pattern().getLengthSteps()), cw=ROLL_CELL_W, rh=26;
        int s=(e.getX()-60)/cw, r=e.getY()/rh; if(s<0||s>=steps||r<0||r>=25) return;
        int midi=pianoTop-r; Channel c=channel(); NoteEvent found=null;
        for(NoteEvent n:c.getNotes()) if(n.getMidi()==midi && s>=n.getStartStep() && s<n.getStartStep()+n.getLengthSteps()) found=n;
        if(SwingUtilities.isRightMouseButton(e)){ if(found!=null) blockAdjustDialog(selRow,found); return; }
        pushUndo(); if(found!=null) c.getNotes().remove(found);
        else { c.getNotes().add(new NoteEvent(s,pianoLen,midi,0.9f,-1.0,0,0.0,0f,-1f,1.0,0f,null));
            session.liveNoteOn(c.getInstrument(),midi,0.9f,selRow); startAudio(); }
        changed();
    }
    JPanel playlistTab(){
        JPanel root=vbox(); root.add(head("Playlist — arrange patterns into the song"));
        root.add(flow(btn("▶ Play Song",e->playSong()), btn("■ Stop",e->stopAll()),
            lab("Time signature:"), combo(new String[]{"4/4","3/4","6/8"},project.getStepsPerBar()==16?0:project.getStepsPerBar()==12?1:2,
                i->{pushUndo(); project.setStepsPerBar(new int[]{16,12,12}[i]); changed();}),
            btn("Sections",e->sectionsDialog()),
            btn("+ Pattern",e->{pushUndo(); withAudioLock(()->project.getPatterns().add(new Pattern("Pattern "+(project.getPatterns().size()+1),32,Channel.Companion.defaultChannels()))); changed();})));
        int bars=Math.max(16,project.songLengthBars()+4);
        JPanel grid=new JPanel(new GridLayout(0,bars+1,3,3)); grid.setBackground(bg);
        grid.add(lab("Pattern \\ Bar")); for(int b=0;b<bars;b++) grid.add(lab(String.valueOf(b+1)));
        for(int pi=0;pi<project.getPatterns().size();pi++){ final int pidx=pi; Pattern pat=project.getPatterns().get(pi);
            grid.add(btn(pat.getName(),e->{selPattern=pidx; session.setPatternIndex(pidx); tabs.setSelectedIndex(0);}));
            for(int b=0;b<bars;b++){ final int bar=b; boolean on=false;
                for(Block bl:project.getBlocks()) if(bl.getPatternIndex()==pi&&bl.getStartBar()==b) on=true;
                JButton cell=btn(on?"█":"·",e->{pushUndo(); Block found=null;
                    for(Block bl:project.getBlocks()) if(bl.getPatternIndex()==pidx&&bl.getStartBar()==bar) found=bl;
                    if(found!=null) project.getBlocks().remove(found); else project.getBlocks().add(new Block(pidx,bar));
                    changed();});
                if(on) cell.setBackground(accent); grid.add(cell); } }
        root.add(scroll(grid));
        root.add(head("Vocal tracks and loaded clips in the song"));
        VocalGridRows.INSTANCE.ensure(project);
        for(VocalTrack t:project.getVocalTracks())
            root.add(flow(lab(t.getName()+" — "+TrackMix.INSTANCE.takesOn(project,t.getId()).size()+" takes"),
                btn("▶ Play With Grid",e->{session.setPatternVocalTrackId(t.getId()); playPattern(true);}),
                btn("Open Vocals",e->tabs.setSelectedIndex(TAB_VOCALS))));
        for(int i=0;i<project.getAudioClips().size();i++){ AudioClip c=project.getAudioClips().get(i); final int idx=i;
            root.add(flow(lab(c.getDisplayName()+" — bar "+(c.getStartBar()+1)),
                btn("Edit Clip",e->{selAudioClip=idx; clipEditorDialog(c);}),
                btn("Remove Clip",e->{pushUndo(); project.getAudioClips().remove(idx); changed();}))); }
        root.add(flow(btn("Load Audio Clip…",e->importAny("clip")), btn("Load Vocal Audio…",e->importAny("vocal")),
            btn("Chop Audio Into Steps…",e->importAny("chop"))));
        return root;
    }
    void sectionsDialog(){
        JPanel p=vbox(); p.add(head("Sections + time signature"));
        String[] names={"Intro","Verse","Pre-Chorus","Drop","Breakdown","Bridge","Outro"};
        for(SectionLabel s:project.getSections())
            p.add(flow(lab("Bar "+(s.getBar()+1)+": "+s.getName()),btn("Remove",e->{pushUndo(); project.getSections().remove(s); changed();})));
        p.add(flow(combo(names,0,i->{}),btn("Add Section At Bar 1",e->{pushUndo(); project.getSections().add(new SectionLabel(0,names[0])); changed();})));
        p.add(lab("Pick a name above, add it, then remove/re-add to move it. Sections label the song for arranging."));
        JOptionPane.showMessageDialog(frame,p,"Sections",JOptionPane.PLAIN_MESSAGE); refreshAll();
    }
    void clipEditorDialog(AudioClip c){
        JPanel p=vbox(); p.add(head("Clip — "+c.getDisplayName()));
        p.add(sliderRow("Start bar",0,63,c.getStartBar(),v->c.setStartBar((int)Math.round(v))));
        p.add(sliderRow("Trim start (sec)",0,30,c.getTrimStartSec(),v->c.setTrimStartSec(v)));
        p.add(sliderRow("Trim end (sec, -1 = end)",-1,60,c.getTrimEndSec(),v->c.setTrimEndSec(v)));
        p.add(sliderRow("Loop count",1,16,c.getLoopCount(),v->c.setLoopCount((int)Math.round(v))));
        p.add(sliderRow("Volume",0,1.5,c.getVolume(),v->c.setVolume((float)v)));
        p.add(sliderRow("Pan",-1,1,c.getPan(),v->c.setPan((float)v)));
        p.add(sliderRow("Pitch (semitones)",-12,12,c.getPitchSemitones(),v->c.setPitchSemitones(v)));
        p.add(sliderRow("Speed ×",0.5,2,c.getSpeed(),v->c.setSpeed(v)));
        p.add(sliderRow("Stretch ×",0.5,2,c.getStretch(),v->c.setStretch(v)));
        p.add(sliderRow("Fade in (sec)",0,5,c.getFadeInSec(),v->c.setFadeInSec(v)));
        p.add(sliderRow("Fade out (sec)",0,5,c.getFadeOutSec(),v->c.setFadeOutSec(v)));
        p.add(sliderRow("Delay send",0,1,c.getDelaySend(),v->c.setDelaySend((float)v)));
        p.add(sliderRow("Reverb send",0,1,c.getReverbSend(),v->c.setReverbSend((float)v)));
        p.add(sliderRow("Chorus send",0,1,c.getChorusSend(),v->c.setChorusSend((float)v)));
        p.add(flow(tog("Reverse clip",c.getReversed(),on->c.setReversed(on)),
            tog("Use voice layers on clip",c.getUseVocalPreset(),on->c.setUseVocalPreset(on))));
        // Voice-effect layers on this clip, in order (v3.22).
        java.util.List<VocalEffectLayer> clipLayers=VocalStack.INSTANCE.ensure(c);
        selAudioLayer=Math.max(0,Math.min(selAudioLayer,clipLayers.size()-1));
        p.add(head("Voice effect layers — in order, top first"));
        for(int i=0;i<clipLayers.size();i++){
            VocalEffectLayer layer=clipLayers.get(i); final int idx=i;
            p.add(flow(lab((idx==selAudioLayer?"▶ ":"")+(idx+1)+". "+layer.getName()
                    +(layer.getBypass()?" (bypassed)":"")),
                btn("✏ Edit",e->{selAudioLayer=idx; session.invalidateProcessed(); changed();}),
                tog("Bypass",layer.getBypass(),on->{VocalStack.INSTANCE.setBypass(c,idx,on);
                    session.invalidateProcessed(); autosave();}),
                btn("⬆ Up",e->{selAudioLayer=VocalStack.INSTANCE.move(c,idx,-1);
                    session.invalidateProcessed(); autosave();}),
                btn("⬇ Down",e->{selAudioLayer=VocalStack.INSTANCE.move(c,idx,1);
                    session.invalidateProcessed(); autosave();}),
                btn("✕ Remove",e->{VocalStack.INSTANCE.remove(c,idx);
                    selAudioLayer=Math.max(0,Math.min(selAudioLayer,c.getEffectLayers().size()-1));
                    session.invalidateProcessed(); autosave();})));
        }
        VocalEffectLayer editLayer=clipLayers.get(selAudioLayer);
        VocalParams cp=editLayer.getParams();
        p.add(flow(lab("Preset for layer "+(selAudioLayer+1)+":"),
            combo(presetNames(),editLayer.getPreset().ordinal(),i->{
                VocalPreset vp=VocalPreset.values()[i];
                editLayer.setName(vp.getDisplayName()); editLayer.setPreset(vp);
                editLayer.setParams(VocalChain.INSTANCE.paramsFor(vp));
                if(selAudioLayer==0){c.setPreset(vp); c.setParams(editLayer.getParams());}
                session.invalidateProcessed(); autosave();})));
        p.add(flow(lab("Add preset as layer:"),
            combo(presetNames(),addLayerPresetIdx,i->addLayerPresetIdx=i),
            btn("＋ Add Preset As Layer",e->{
                int at=VocalStack.INSTANCE.addPreset(c,VocalPreset.values()[addLayerPresetIdx]);
                if(at<0){status("Most layers is "+VocalStack.MAX_LAYERS+".");return;}
                selAudioLayer=at; session.invalidateProcessed(); autosave();
                status("Layer added on clip. Close and reopen Edit Clip to see the list.");})));
        p.add(sliderRow("Layer pitch (semitones)",-12,12,cp.getPitchShift(),v->{cp.setPitchShift(v); session.invalidateProcessed();}));
        p.add(sliderRow("Layer formant shift",-12,12,cp.getFormantShift(),v->{cp.setFormantShift(v); session.invalidateProcessed();}));
        p.add(sliderRow("Layer distortion amount",0,1,cp.getDistortionAmount(),v->{cp.setDistortionAmount((float)v); session.invalidateProcessed();}));
        p.add(flow(lab("Layer distortion kind:"),combo(
            Arrays.stream(DistortionType.values()).map(DistortionType::getDisplayName).toArray(String[]::new),
            cp.getDistortionType().ordinal(),i->{cp.setDistortionType(DistortionType.values()[i]);
                session.invalidateProcessed();})));
        p.add(sliderRow("Layer chorus amount",0,2,cp.getChorusAmount(),v->{cp.setChorusAmount((float)v); session.invalidateProcessed();}));
        p.add(sliderRow("Layer delay / echo amount",0,2,cp.getDelayAmount(),v->{cp.setDelayAmount((float)v); session.invalidateProcessed();}));
        p.add(sliderRow("Layer reverb amount",0,2,cp.getReverbAmount(),v->{cp.setReverbAmount((float)v); session.invalidateProcessed();}));
        p.add(sliderRow("Layer ring mod amount",0,2,cp.getRingModAmount(),v->{cp.setRingModAmount((float)v); session.invalidateProcessed();}));
        p.add(sliderRow("Layer bitcrush amount",0,2,cp.getBitcrushAmount(),v->{cp.setBitcrushAmount((float)v); session.invalidateProcessed();}));
        p.add(sliderRow("Layer correction strength",0,1,cp.getCorrectionStrength(),v->{cp.setCorrectionStrength((float)v); session.invalidateProcessed();}));
        p.add(sliderRow("Layer correction speed",0,1,cp.getCorrectionSpeed(),v->{cp.setCorrectionSpeed((float)v); session.invalidateProcessed();}));
        String[] clipScales=StudioTools.INSTANCE.getCORRECTION_SCALES().toArray(new String[0]);
        int clipScaleIdx=java.util.Arrays.asList(clipScales).indexOf(
            cp.getCorrectionScale().isEmpty()?(cp.getCorrectionMinor()?"Minor":"Major"):cp.getCorrectionScale());
        p.add(flow(lab("Correction key:"),combo(new String[]{"C","C#","D","D#","E","F","F#","G","G#","A","A#","B"},
                cp.getCorrectionKey(),i->{cp.setCorrectionKey(i); session.invalidateProcessed();}),
            lab("Scale:"),combo(clipScales,Math.max(0,clipScaleIdx),i->{
                cp.setCorrectionScale(clipScales[i]); session.invalidateProcessed();}),
            tog("Formant keep",cp.getFormantKeep(),on->{cp.setFormantKeep(on);
                session.invalidateProcessed();})));
        JOptionPane.showMessageDialog(frame,scroll(p),"Edit Clip",JOptionPane.PLAIN_MESSAGE); session.invalidateProcessed(); changed();
    }
    // ---------- Instruments / Effects ----------
    JPanel shapePanel(Channel c){
        JPanel p=vbox(); SoundShape sh=c.getShape();
        p.add(lab("Main sound = how every new block on this row starts. Blocks with their own tweak (★) keep their tweak on top."));
        p.add(head("One-tap shaping"));
        JPanel macros=new JPanel(new GridLayout(0,3,6,6)); macros.setBackground(bg);
        for(DarkTools.Macro m:DarkTools.INSTANCE.getMACROS())
            macros.add(btn("✦ "+m.getName(),e->{pushUndo(); m.getApply().invoke(c); changed(); status(m.getName()+" shaping applied — "+m.getBlurb());}));
        p.add(macros);
        p.add(sliderRow("Volume",0,1.5,c.getVolume(),v->c.setVolume((float)v)));
        p.add(sliderRow("Pan",-1,1,c.getPan(),v->c.setPan((float)v)));
        p.add(sliderRow("Distortion",0,1,sh.getDistortion(),v->sh.setDistortion((float)v)));
        p.add(flow(lab("Distortion kind:"),combo(Arrays.stream(DistortionType.values()).map(DistortionType::getDisplayName).toArray(String[]::new),
            sh.getDistortionType().ordinal(),i->sh.setDistortionType(DistortionType.values()[i]))));
        p.add(sliderRow("Pitch (semitones)",-24,24,sh.getPitchSemitones(),v->sh.setPitchSemitones(v)));
        p.add(sliderRow("Fine pitch (cents)",-100,100,sh.getFineCents(),v->sh.setFineCents(v)));
        p.add(flow(lab("Octave shift:"),combo(new String[]{"-2 octaves","-1 octave","Normal","+1 octave","+2 octaves"},sh.getOctave()+2,i->sh.setOctave(i-2))));
        p.add(sliderRow("Tone (dark–bright)",-1,1,sh.getTone(),v->sh.setTone((float)v)));
        p.add(sliderRow("Filter cutoff",0,1,c.getCutoff(),v->c.setCutoff((float)v)));
        p.add(sliderRow("Resonance",0,1,sh.getResonance(),v->sh.setResonance((float)v)));
        p.add(sliderRow("Drive",0,1,c.getDrive(),v->c.setDrive((float)v)));
        p.add(sliderRow("Attack ×",0.1,6,sh.getAttackScale(),v->sh.setAttackScale((float)v)));
        p.add(sliderRow("Length ×",0.08,5,sh.getLengthScale(),v->sh.setLengthScale((float)v)));
        p.add(sliderRow("Warmth",0,1,sh.getWarmth(),v->sh.setWarmth((float)v)));
        p.add(sliderRow("Glide (portamento)",0,1,sh.getGlide(),v->sh.setGlide((float)v)));
        p.add(sliderRow("Detune width",0,2.5,sh.getDetuneWidth(),v->sh.setDetuneWidth((float)v)));
        p.add(sliderRow("Sidechain pump",0,1,sh.getSidechain(),v->sh.setSidechain((float)v)));
        p.add(sliderRow("Sustain (-1 = instrument's own)",-1,1,sh.getSustain(),v->sh.setSustain((float)v)));
        p.add(sliderRow("LFO wobble",0,1,sh.getLfoAmount(),v->sh.setLfoAmount((float)v)));
        p.add(sliderRow("LFO speed",0,1,sh.getLfoRate(),v->sh.setLfoRate((float)v)));
        p.add(sliderRow("Trance gate",0,1,sh.getGateAmount(),v->sh.setGateAmount((float)v)));
        p.add(sliderRow("Stutter",0,1,sh.getStutterAmount(),v->sh.setStutterAmount((float)v)));
        p.add(sliderRow("Delay echo send",0,1,c.getDelaySend(),v->c.setDelaySend((float)v)));
        p.add(sliderRow("Reverb send",0,1,c.getReverbSend(),v->c.setReverbSend((float)v)));
        p.add(sliderRow("Chorus send",0,1,c.getChorusSend(),v->c.setChorusSend((float)v)));
        return p;
    }
    JPanel instrumentsTab(){
        JPanel root=vbox(); Channel c=channel();
        root.add(head("Instruments — 109 sounds, row: "+c.displayName()));
        root.add(flow(btn("Sound ▾ (all 109)",e->instrumentPicker(selRow,false)),
            btn("+ Add Row",e->addRowDialog()),
            btn("▶ Hear This Sound",e->{session.liveNoteOn(c.getInstrument(),c.getInstrument().getDefaultMidi(),0.9f,selRow); startAudio();}),
            btn("Load My Own Sample For This Row…",e->importAny("sample"))));
        JPanel cats=new JPanel(new GridLayout(0,3,6,6)); cats.setBackground(bg);
        for(InstrumentCategory cat:InstrumentCategory.values()){
            long n=Arrays.stream(InstrumentId.values()).filter(i->i.getCategory()==cat).count();
            cats.add(btn(cat.getDisplayName()+" ("+n+")",e->instrumentPicker(selRow,false)));
        }
        root.add(cats);
        root.add(head("Shape Sound — "+c.displayName()));
        root.add(shapePanel(c));
        root.add(head("Sound presets"));
        JPanel presets=flow();
        for(UserSoundPreset preset:SoundPresets.INSTANCE.forInstrument(c.getInstrument()))
            presets.add(btn(preset.getName(),e->{pushUndo(); preset.applyTo(c); changed(); status(preset.getName()+" on "+c.displayName()+".");}));
        root.add(presets);
        root.add(head("My Sounds"));
        JPanel mine=flow();
        for(UserSoundPreset preset:project.getUserSoundPresets())
            mine.add(btn(preset.getName()+" — "+preset.getInstrument().getDisplayName(),e->{pushUndo(); preset.applyTo(c); changed();}));
        if(project.getUserSoundPresets().isEmpty()) mine.add(lab("No saved sounds yet. Shape a sound you love, then Save This Sound."));
        root.add(mine);
        root.add(flow(btn("Save This Sound (My Sounds)",e->{String n=ask("Name this sound:",c.displayName()+" sound"); if(n!=null){pushUndo();
                project.getUserSoundPresets().add(UserSoundPreset.Companion.fromChannel(n,c)); changed(); status(n+" saved in My Sounds.");}}),
            btn("Copy This Sound",e->{shapeClipboard=UserSoundPreset.Companion.fromChannel("copied",c); status("Sound copied.");}),
            btn("Paste Sound",e->{if(shapeClipboard!=null){pushUndo(); shapeClipboard.applyTo(c); changed();}}),
            btn("Reset Sound",e->{pushUndo(); c.setShape(new SoundShape()); changed();}),
            btn("Apply Main Sound To All Blocks (clear ★)",e->{if(confirm("Clear every block tweak on this row so all blocks follow the main sound?")){
                pushUndo(); for(NoteEvent n:c.getNotes()) n.clearBlockAdjustments(); changed();}})));
        return root;
    }
    JPanel effectsTab(){
        JPanel root=vbox(); Channel c=channel();
        root.add(head("Effects — "+c.displayName()));
        root.add(sliderRow("Drive",0,1,c.getDrive(),v->c.setDrive((float)v)));
        root.add(sliderRow("Filter cutoff",0,1,c.getCutoff(),v->c.setCutoff((float)v)));
        root.add(sliderRow("Delay send",0,1,c.getDelaySend(),v->c.setDelaySend((float)v)));
        root.add(sliderRow("Reverb send",0,1,c.getReverbSend(),v->c.setReverbSend((float)v)));
        root.add(sliderRow("Chorus send",0,1,c.getChorusSend(),v->c.setChorusSend((float)v)));
        root.add(head("EQ + compressor (this channel)"));
        root.add(sliderRow("EQ low",-1,1,c.getEqLow(),v->c.setEqLow((float)v)));
        root.add(sliderRow("EQ mid",-1,1,c.getEqMid(),v->c.setEqMid((float)v)));
        root.add(sliderRow("EQ high",-1,1,c.getEqHigh(),v->c.setEqHigh((float)v)));
        root.add(sliderRow("Compressor",0,1,c.getCompAmount(),v->c.setCompAmount((float)v)));
        root.add(flow(lab("Bus:"),combo(new String[]{"(none)","Drums","Bass","Music","Vocals","FX"},busIndex(c.getBus()),
            i->{c.setBus(new String[]{"","Drums","Bass","Music","Vocals","FX"}[i]); autosave();})));
        root.add(head("Groove: swing + humanize"));
        root.add(sliderRow("Swing",0,0.6,project.getSwing(),v->project.setSwing((float)v)));
        root.add(sliderRow("Humanize",0,0.5,project.getHumanize(),v->project.setHumanize((float)v)));
        root.add(btn("Apply Groove To Pattern Notes",e->{pushUndo(); int n=StudioTools.INSTANCE.applyGroove(pattern(),project.getSwing(),project.getHumanize(),42); changed(); status("Groove applied to "+n+" notes.");}));
        root.add(head("Echo / reverb / chorus — every knob, live"));
        root.add(lab("These shape the shared echo, reverb and chorus every row sends into. Move them while it plays — heard right away."));
        root.add(sliderRow("Delay time (beats)",0.05,2,project.getDelayBeats(),v->project.setDelayBeats(v)));
        root.add(sliderRow("Delay feedback (repeats)",0,0.95,project.getDelayFeedback(),v->project.setDelayFeedback((float)v)));
        root.add(sliderRow("Delay level",0,1.5,project.getDelayLevel(),v->project.setDelayLevel((float)v)));
        root.add(sliderRow("Reverb room size",0,1,project.getReverbRoom(),v->project.setReverbRoom((float)v)));
        root.add(sliderRow("Reverb damping (bright–dark)",0,1,project.getReverbDamping(),v->project.setReverbDamping((float)v)));
        root.add(sliderRow("Reverb level",0,1.5,project.getReverbLevel(),v->project.setReverbLevel((float)v)));
        root.add(sliderRow("Chorus speed (Hz)",0.01,8,project.getChorusRateHz(),v->project.setChorusRateHz(v)));
        root.add(sliderRow("Chorus depth (ms)",0,25,project.getChorusDepthMs(),v->project.setChorusDepthMs(v)));
        root.add(sliderRow("Chorus base delay (ms)",1,40,project.getChorusBaseMs(),v->project.setChorusBaseMs(v)));
        root.add(sliderRow("Chorus level",0,1.5,project.getChorusLevel(),v->project.setChorusLevel((float)v)));
        root.add(head("Timing + time signature"));
        root.add(sliderRow("Music timing offset ms",-2000,2000,project.getMusicOffsetMs(),v->project.setMusicOffsetMs(v)));
        root.add(flow(lab("Steps per bar (time signature):"),
            combo(new String[]{"16 — 4/4 (usual)","12 — 3/4 waltz","24 — 6/8","8 — 2/4","20 — 5/4","28 — 7/4"},
                switch(project.getStepsPerBar()){case 12->1;case 24->2;case 8->3;case 20->4;case 28->5;default->0;},
                i->{pushUndo(); project.setStepsPerBar(new int[]{16,12,24,8,20,28}[i]); changed();
                    status("Steps per bar: "+project.getStepsPerBar()+". Vocal blocks keep their grid steps.");})));
        root.add(head("Mastering"));
        root.add(flow(lab("Master preset:"),combo(new String[]{"Club Loud","Streaming","Raw"},masterIndex(),i->{project.setMasterPreset(new String[]{"Club Loud","Streaming","Raw"}[i]); autosave();})));
        root.add(sliderRow("Master volume",0,1.5,project.getMasterVolume(),v->project.setMasterVolume((float)v)));
        root.add(flow(tog("Normalize on export",project.getExportNormalize(),on->{project.setExportNormalize(on); autosave();}),
            tog("Fade out at song end",project.getExportFadeOut(),on->{project.setExportFadeOut(on); autosave();})));
        root.add(head("Automation lanes (draw curves)"));
        for(AutomationLane lane:project.getAutomation())
            root.add(flow(lab("Row "+(lane.getChannelIndex()+1)+" "+lane.getParam()+" — "+lane.getPoints().size()+" points"),
                btn("Add Point (step 0, 0.5)",e->{pushUndo(); lane.getPoints().add(new AutoPoint(0,0.5f)); changed();}),
                btn("Clear Lane",e->{pushUndo(); project.getAutomation().remove(lane); changed();})));
        root.add(flow(combo(new String[]{"volume","pan","cutoff","drive","delaySend","reverbSend","chorusSend"},0,i->{}),
            btn("Add Automation Lane For This Row",e->{pushUndo(); project.getAutomation().add(new AutomationLane(selRow,"volume",new ArrayList<>())); changed();})));
        root.add(head("Dark tools (one-tap, on a rendered row)"));
        root.add(lab("Ring mod, comb resonance, formant shaping, de-esser, gate, stutter, telephone, multiband distortion and convolution rooms are built into the vocal rack and shaping macros — open Vocals for the full rack."));
        root.add(btn("Open Vocal Rack",e->tabs.setSelectedIndex(TAB_VOCALS)));
        return root;
    }
    int busIndex(String b){ String[] all={"","Drums","Bass","Music","Vocals","FX"}; for(int i=0;i<all.length;i++) if(all[i].equals(b)) return i; return 0; }
    int masterIndex(){ String[] all={"Club Loud","Streaming","Raw"}; for(int i=0;i<all.length;i++) if(all[i].equals(project.getMasterPreset())) return i; return 1; }
    // ---------- Vocals ----------
    /** Per-row vocal adjustment boxes: this row's own volume, pan,
     *  preset (all 57), pitch, tone, macros, distortion, space/reverb.
     *  Non-modal and live: adjust while listening, like the Vocals tab. */


    /** The layer the preset/rack knobs are editing right now. */
    VocalEffectLayer selLayer(VocalTrack t){
        java.util.List<VocalEffectLayer> layers=VocalStack.INSTANCE.ensure(t);
        selVocalLayer=Math.max(0,Math.min(selVocalLayer,layers.size()-1));
        return layers.get(selVocalLayer);
    }
    VocalParams selParams(VocalTrack t){ return selLayer(t).getParams(); }
    String[] presetNames(){
        String[] names=new String[VocalPreset.values().length];
        for(int i=0;i<names.length;i++) names[i]=VocalPreset.values()[i].getDisplayName();
        return names;
    }
    /**
     * Voice-effect stack (v3.22), plain list in order, top first:
     * Layer 1 hears the recording, Layer 2 hears Layer 1, and so
     * on. Add any preset (or saved version) as a new layer, move
     * layers up/down, bypass one to hear without it, remove one,
     * Edit chooses which layer every knob below shapes. All of it
     * is heard live while the vocal plays. Apply / Bake makes a
     * new copy with the whole stack baked in; the original row
     * and recording stay exactly as they were, so she can layer
     * and bake again on the copy.
     */
    JPanel vocalStackPanel(VocalTrack t,Runnable after){
        java.util.List<VocalEffectLayer> layers=VocalStack.INSTANCE.ensure(t);
        selVocalLayer=Math.max(0,Math.min(selVocalLayer,layers.size()-1));
        JPanel box=section("🧱 Voice effect layers — "+t.getName()
            +" (in order, top first — heard live)");
        box.add(lab("Layer 1 hears your recording. Layer 2 hears Layer 1, and so on. "
            +"Order matters: distortion before reverb sounds different from reverb before distortion."));
        for(int i=0;i<layers.size();i++){
            VocalEffectLayer layer=layers.get(i); final int idx=i;
            box.add(flow(
                lab((idx==selVocalLayer?"▶ ":"")+(idx+1)+". "+layer.getName()
                    +(layer.getBypass()?" (bypassed — not heard)":"")),
                btn(idx==selVocalLayer?"✏ Editing this layer":"✏ Edit",e->{
                    selVocalLayer=idx; after.run();
                    status("Editing layer "+(idx+1)+" ("+layer.getName()+") — every knob below shapes this layer, live.");}),
                tog("Bypass",layer.getBypass(),on->{pushUndo();
                    VocalStack.INSTANCE.setBypass(t,idx,on);
                    VocalStack.INSTANCE.syncToClips(project,t); after.run();
                    status("Layer "+(idx+1)+" "+(on?"bypassed — hear the stack without it.":"back on."));}),
                btn("⬆ Up",e->{pushUndo(); selVocalLayer=VocalStack.INSTANCE.move(t,idx,-1);
                    VocalStack.INSTANCE.syncToClips(project,t); after.run();
                    status("Layers now: "+VocalStack.INSTANCE.describe(VocalStack.INSTANCE.effective(t)));}),
                btn("⬇ Down",e->{pushUndo(); selVocalLayer=VocalStack.INSTANCE.move(t,idx,1);
                    VocalStack.INSTANCE.syncToClips(project,t); after.run();
                    status("Layers now: "+VocalStack.INSTANCE.describe(VocalStack.INSTANCE.effective(t)));}),
                btn("✕ Remove",e->{pushUndo(); VocalStack.INSTANCE.remove(t,idx);
                    selVocalLayer=Math.max(0,Math.min(selVocalLayer,t.getEffectLayers().size()-1));
                    VocalStack.INSTANCE.syncToClips(project,t); after.run();
                    status("Layer removed. Layers now: "
                        +VocalStack.INSTANCE.describe(VocalStack.INSTANCE.effective(t)));})));
        }
        box.add(flow(lab("Add a preset as a new layer:"),
            combo(presetNames(),addLayerPresetIdx,i->addLayerPresetIdx=i),
            btn("＋ Add Preset As Layer",e->{pushUndo();
                VocalPreset vp=VocalPreset.values()[addLayerPresetIdx];
                int at=VocalStack.INSTANCE.addPreset(t,vp);
                if(at<0){ status("That is "+VocalStack.MAX_LAYERS+" layers — the most this computer should run at once. Remove or bypass one first."); return; }
                selVocalLayer=at; VocalStack.INSTANCE.syncToClips(project,t); after.run(); previewVocal();
                status(vp.getDisplayName()+" added as layer "+(at+1)+". Layers now: "
                    +VocalStack.INSTANCE.describe(VocalStack.INSTANCE.effective(t)));})));
        if(!project.getUserVocalPresets().isEmpty()){
            String[] saved=project.getUserVocalPresets().stream()
                .map(UserVocalPreset::getName).toArray(String[]::new);
            addLayerSavedIdx=Math.max(0,Math.min(addLayerSavedIdx,saved.length-1));
            box.add(flow(lab("Add a saved version as a layer:"),
                combo(saved,addLayerSavedIdx,i->addLayerSavedIdx=i),
                btn("＋ Add Saved As Layer",e->{pushUndo();
                    UserVocalPreset uv=project.getUserVocalPresets().get(
                        Math.min(addLayerSavedIdx,project.getUserVocalPresets().size()-1));
                    int at=VocalStack.INSTANCE.addUserPreset(t,uv);
                    if(at<0){ status("Not enough layer room for that saved version (most is "
                        +VocalStack.MAX_LAYERS+" layers). Remove one first."); return; }
                    selVocalLayer=at; VocalStack.INSTANCE.syncToClips(project,t); after.run(); previewVocal();
                    status(uv.getName()+" added as layer(s) from "+(at+1)+".");})));
        }
        box.add(voicePitcherPanel(t,after));
        box.add(flow(
            btn("✔ Apply / Bake Stack — new copy, original kept",e->saveVocalsThisWay(t)),
            lab("Bakes every layer into a new vocal on its own new row. "
                +"Add more layers on that copy and bake again, as many times as you want.")));
        return box;
    }

    /**
     * Voice Pitcher (v3.24): pitch + formant together so a voice
     * can sound more feminine, more masculine, childlike or
     * monstrous, with the WHOLE chain in this one place —
     * distortion kind + drive, scream, cluster, chorus, echo,
     * reverb, ring-mod, bitcrush, EQ/tone, gate, compression
     * and the rest — each its own live knob on the layer being
     * edited. Presets are starting points added as a new layer
     * on top (stack, reorder, bypass, remove, bake like any
     * layer); aggrotech / hellektro / harsh variants carry the
     * full genre chain in one layer.
     */
    JPanel voicePitcherPanel(VocalTrack t,Runnable after){
        VocalEffectLayer layer=selLayer(t);
        VocalParams q=layer.getParams();
        JPanel box=section("🎚 Voice Pitcher — layer "+(selVocalLayer+1)
            +" ("+layer.getName()+"), every knob live while it plays");
        box.add(lab("Pitch and formant together change how feminine, masculine, "
            +"childlike or monstrous a voice sounds. Pick a starting point — "
            +"it adds as a new layer on top — then move the knobs while it plays. "
            +"Bake it into a new copy when you love it; the original is kept."));
        JPanel presets=flow(lab("Voice Pitcher presets (add as layer):"));
        for(VocalPreset vp:VoicePitcher.INSTANCE.getPRESETS())
            presets.add(btn("＋ "+VoicePitcher.INSTANCE.shortName(vp),e->{pushUndo();
                int at=VocalStack.INSTANCE.addPreset(t,vp);
                if(at<0){ status("That is "+VocalStack.MAX_LAYERS+" layers — the most this computer should run at once. Remove or bypass one first."); return; }
                selVocalLayer=at; VocalStack.INSTANCE.syncToClips(project,t); after.run(); previewVocal();
                status(vp.getDisplayName()+" added as layer "+(at+1)
                    +" — move Pitch, Formant, Breathiness and Mix while it plays. Layers now: "
                    +VocalStack.INSTANCE.describe(VocalStack.INSTANCE.effective(t)));}));
        box.add(presets);
        if(VoicePitcher.INSTANCE.isVoicePitcher(layer.getPreset()))
            box.add(lab(VoicePitcher.INSTANCE.describe(layer.getPreset())));
        box.add(sliderRow("Voice Pitcher Pitch (semitones)",-12,12,q.getPitchShift(),v->{q.setPitchShift(v); syncClipParams(t);}));
        box.add(sliderRow("Voice Pitcher Formant",-12,12,q.getFormantShift(),v->{q.setFormantShift(v); syncClipParams(t);}));
        box.add(sliderRow("Voice Pitcher Breathiness",0,1,q.getBreathiness(),v->{q.setBreathiness((float)v); syncClipParams(t);}));
        box.add(sliderRow("Voice Pitcher Mix (0 = original voice, 1 = all pitched)",0,1,q.getVoicePitcherMix(),v->{q.setVoicePitcherMix((float)v); syncClipParams(t);}));
        box.add(flow(tog("Formant keep (voice keeps its body)",q.getFormantKeep(),
            on->{q.setFormantKeep(on); syncClipParams(t);})));
        box.add(lab("Full chain, same layer — distortion, scream and every other adjustment:"));
        box.add(sliderRow("Distortion drive / amount",0,1,q.getDistortionAmount(),v->{q.setDistortionAmount((float)v); syncClipParams(t);}));
        box.add(flow(lab("Distortion kind:"),combo(
            Arrays.stream(DistortionType.values()).map(DistortionType::getDisplayName).toArray(String[]::new),
            q.getDistortionType().ordinal(),i->{q.setDistortionType(DistortionType.values()[i]); syncClipParams(t);})));
        box.add(sliderRow("Scream amount",0,1,q.getScreamAmount(),v->{q.setScreamAmount((float)v); syncClipParams(t);}));
        box.add(sliderRow("Cluster (pitch-cluster voices)",0,1,q.getCluster(),v->{q.setCluster((float)v); syncClipParams(t);}));
        box.add(sliderRow("Monster (octave-down layer)",0,1,q.getMonster(),v->{q.setMonster((float)v); syncClipParams(t);}));
        box.add(sliderRow("Grit (saturation)",0,1,q.getGrit(),v->{q.setGrit((float)v); syncClipParams(t);}));
        box.add(sliderRow("Metal (ring mod + crush)",0,1,q.getMetal(),v->{q.setMetal((float)v); syncClipParams(t);}));
        box.add(sliderRow("Space (echo + reverb send)",0,1,q.getSpace(),v->{q.setSpace((float)v); syncClipParams(t);}));
        box.add(sliderRow("Words (clean blend)",0,1,q.getWords(),v->{q.setWords((float)v); syncClipParams(t);}));
        box.add(lab("Each effect its own knob (1 = as the preset sounds, 0 = off, 2 = double):"));
        box.add(sliderRow("Chorus amount",0,2,q.getChorusAmount(),v->{q.setChorusAmount((float)v); syncClipParams(t);}));
        box.add(sliderRow("Delay / echo amount",0,2,q.getDelayAmount(),v->{q.setDelayAmount((float)v); syncClipParams(t);}));
        box.add(sliderRow("Reverb amount",0,2,q.getReverbAmount(),v->{q.setReverbAmount((float)v); syncClipParams(t);}));
        box.add(sliderRow("Ring mod amount",0,2,q.getRingModAmount(),v->{q.setRingModAmount((float)v); syncClipParams(t);}));
        box.add(sliderRow("Bitcrush amount",0,2,q.getBitcrushAmount(),v->{q.setBitcrushAmount((float)v); syncClipParams(t);}));
        box.add(sliderRow("EQ / Tone (dark–bright)",-1,1,q.getToneEq(),v->{q.setToneEq((float)v); syncClipParams(t);}));
        box.add(sliderRow("Noise gate",0,1,q.getGateAmount(),v->{q.setGateAmount((float)v); syncClipParams(t);}));
        box.add(sliderRow("Compression amount",0,1,q.getCompressionAmount(),v->{q.setCompressionAmount((float)v); syncClipParams(t);}));
        box.add(sliderRow("De-esser",0,1,q.getDeEss(),v->{q.setDeEss((float)v); syncClipParams(t);}));
        box.add(sliderRow("Harmonizer",0,1,q.getHarmonizer(),v->{q.setHarmonizer((float)v); syncClipParams(t);}));
        box.add(sliderRow("Flanger",0,1,q.getFlanger(),v->{q.setFlanger((float)v); syncClipParams(t);}));
        box.add(sliderRow("Phaser",0,1,q.getPhaser(),v->{q.setPhaser((float)v); syncClipParams(t);}));
        box.add(sliderRow("Vocoder",0,1,q.getVocoderAmount(),v->{q.setVocoderAmount((float)v); syncClipParams(t);}));
        box.add(sliderRow("Telephone",0,1,q.getTelephone(),v->{q.setTelephone((float)v); syncClipParams(t);}));
        box.add(sliderRow("Megaphone",0,1,q.getMegaphone(),v->{q.setMegaphone((float)v); syncClipParams(t);}));
        box.add(sliderRow("Whisper enhance",0,1,q.getWhisperEnhance(),v->{q.setWhisperEnhance((float)v); syncClipParams(t);}));
        box.add(sliderRow("Growl enhance",0,1,q.getGrowlEnhance(),v->{q.setGrowlEnhance((float)v); syncClipParams(t);}));
        box.add(sliderRow("Stutter",0,1,q.getStutter(),v->{q.setStutter((float)v); syncClipParams(t);}));
        box.add(flow(
            btn("▶ Play Vocal With Effect (adjust while listening)",e->previewVocal()),
            btn("✔ Apply / Bake Stack — new copy, original kept",e->saveVocalsThisWay(t)),
            lab("Bakes Voice Pitcher and every layer into a new vocal; original kept.")));
        return box;
    }
    /** Save My Version: name this row's preset+rack as her own
     *  preset, saved inside the song (DarkFamiliar parity). */
    void saveMyVersion(VocalTrack t){
        VocalStack.INSTANCE.ensure(t);
        String fallback=t.getEffectLayers().size()>1
            ? t.getName()+" stack ("+t.getEffectLayers().size()+" layers)"
            : t.getPreset().getDisplayName()+" (mine)";
        String n=ask("Name your voice preset / stack:",fallback);
        if(n==null) return;
        pushUndo();
        project.getUserVocalPresets().removeIf(u->u.getName().equals(n));
        java.util.List<VocalEffectLayer> savedLayers=new ArrayList<>();
        for(VocalEffectLayer l:t.getEffectLayers()) savedLayers.add(l.copy());
        project.getUserVocalPresets().add(new UserVocalPreset(
            n,t.getPreset(),t.getParams().copy(),savedLayers));
        changed(); status("Saved \""+n+"\" — all "+savedLayers.size()
            +" layer(s), in the panel and Vocals page, saved inside this song. "
            +"Add it as a layer anywhere.");
    }
    /** Hear All Takes on a row, one after another with its effect. */
    void hearAllTakes(VocalTrack t){
        List<VocalClip> takes=TrackMix.INSTANCE.takesOn(project,t.getId());
        if(takes.isEmpty()){ status("No takes on "+t.getName()+" yet."); return; }
        int total=0; List<float[]> parts=new ArrayList<>();
        for(VocalClip c:takes){
            float[] whole=vocalAudio.get(c.getFileName()); if(whole==null) continue;
            float[] a=pieceAudio(c,whole);
            float[] rendered=hearOriginal
                ? stereoOf(a)
                : LiveVocalKt.bakeVocalStack(a,layersForClip(c,t),project.getBpm(),48000);
            parts.add(rendered); total+=rendered.length+4800;
        }
        if(parts.isEmpty()){ status("Those recordings could not be found on this computer."); return; }
        float[] all=new float[total]; int at=0;
        for(float[] part:parts){ System.arraycopy(part,0,all,at,part.length); at+=part.length+4800; }
        session.queueVocalPreview(all,loopPreview); startAudio();
        status("Hearing all "+parts.size()+" takes on "+t.getName()+(loopPreview?" (looping — ■ Stop Vocals stops it).":"."));
    }
    float[] stereoOf(float[] mono){
        float[] out=new float[mono.length*2];
        for(int i=0;i<mono.length;i++){ out[i*2]=mono[i]; out[i*2+1]=mono[i]; }
        return out;
    }
    /** Add Vocal to Song: put the chosen/latest take on this row
     *  at the chosen start bar with this row's sound. */
    void addVocalToSong(VocalTrack t){
        List<VocalClip> takes=TrackMix.INSTANCE.takesOn(project,t.getId());
        VocalClip c=selVocalClip!=null&&selVocalClip.getTrackId()==t.getId()
                &&project.getVocalClips().contains(selVocalClip)
            ? selVocalClip : (takes.isEmpty()?null:takes.get(takes.size()-1));
        if(c==null){ status("Record your voice first, then add it to the song."); return; }
        pushUndo();
        int step=vocalStartsAtBar*project.getStepsPerBar();
        VocalGridRows.INSTANCE.moveBlock(project,c,project.getVocalTracks().indexOf(t),step);
        VocalStack.INSTANCE.ensure(t);
        c.setOwnEffect(false);
        c.getEffectLayers().clear();
        for(VocalEffectLayer l:t.getEffectLayers()) c.getEffectLayers().add(l.copy(true));
        c.setPreset(t.getPreset()); c.setParams(c.getEffectLayers().get(0).getParams());
        selVocalClip=c; changed();
        status(c.getFileName().replace(".wav","")+" is in the song on "+t.getName()
            +" at bar "+(vocalStartsAtBar+1)+" with "+t.getPreset().getDisplayName()+".");
    }
    void playRowWithGrid(VocalTrack t){
        session.setPatternVocalTrackId(t.getId());
        session.setPatternVocals(true); session.setMode(PlayMode.PATTERN);
        session.clearAuditionOverrides(); session.seekStep(0); startAudio();
        status("Playing "+t.getName()+" with the grid music. Adjust while it plays — heard right away. ■ Stop Vocals stops just the vocals.");
    }
    /**
     * THE full vocal panel for one row, on the grid page: every
     * vocal adjustment, filter and voice-changing effect from
     * the Vocals page (same inventory as DarkFamiliar, minus
     * the AI assistant which stays there only). Every control
     * writes this row live — heard on the next block of the
     * already-playing music+vocals, no Apply, no restart.
     * Sync: same track objects as the Vocals tab.
     */
    JPanel vocalPanelPanel(int rowIdx){
        VocalGridRows.INSTANCE.ensure(project);
        rowIdx=Math.max(0,Math.min(rowIdx,project.getVocalTracks().size()-1));
        final int idx=rowIdx;
        VocalTrack t=project.getVocalTracks().get(idx);
        VocalParams pp=selParams(t);
        JPanel root=section("🎛 Full vocal panel — "+t.getName()
            +" (every adjustment, live while it plays — no restart)");
        root.add(lab(GridVocalPanel.INSTANCE.presetDescription(selLayer(t).getPreset())));
        // Record / play deck, grouped like the Vocals page.
        JPanel deck=section("Record & Play — "+t.getName());
        deck.add(flow(
            bigBtn(hearMyself?"■ Hear Myself Live: ON — tap to stop":"🎧 Hear Myself Live",
                e->{selTrack=idx; toggleHearMyself();}),
            lab("Hear your mic through this row's every vocal setting, live while you tweak. Headphones best — speakers can squeal (feedback).")));
        deck.add(flow(
            btn("● Record Vocals Alone (NO music)",e->{selTrack=idx; startMic("vocalAlone");}),
            btn("● Record Over Music",e->{selTrack=idx; startMic("vocalOver");}),
            micRecording?btn("■ Stop — Keep This Take",e->stopMic()):lab(""),
            tog("Alone count-in clicks",vocalAloneCountIn,on->vocalAloneCountIn=on),
            tog("Alone metronome clicks",vocalAloneMetronome,on->vocalAloneMetronome=on),
            tog("Over-music count-in",vocalOverCountIn,on->vocalOverCountIn=on)));
        deck.add(flow(
            lab("Record onto:"),combo(trackNames(),idx,i->{selTrack=i; vocalPanelRow=i; vocalRowSelected=true; refreshAll();}),
            btn("＋ Add Vocal Row",e->{pushUndo(); selTrack=VocalGridRows.INSTANCE.addRow(project,null);
                vocalPanelRow=selTrack; vocalRowSelected=true; changed();}),
            btn("Sync — Align All Tracks",e->{pushUndo(); int n=TrackMix.INSTANCE.alignAll(project); changed();
                status("Aligned "+n+" tracks.");}),
            tog("Music mute",project.getMusicMute(),on->{project.setMusicMute(on); autosave();}),
            tog("Music solo",project.getMusicSolo(),on->{project.setMusicSolo(on); autosave();}),
            tog("Vocals mute",project.getVocalMute(),on->{project.setVocalMute(on); autosave();}),
            tog("Vocals solo",project.getVocalSolo(),on->{project.setVocalSolo(on); autosave();})));
        deck.add(flow(
            btn("▶ Play Both",e->playBoth()),
            btn("▶ Just Vocals",e->playJustVocals()),
            btn("▶ Play Vocals + Pattern",e->playPattern(true)),
            btn("▶ Play This Row With Grid",e->playRowWithGrid(t)),
            btn("▶ Play Vocal With Effect (adjust while listening)",e->{selTrack=idx; previewVocal();}),
            btn("■ Stop Vocals",e->{session.stopVocalPlaybacks(); status("Vocals stopped — music keeps playing. Your pattern did not change.");}),
            btn("■ Stop Vocals + Grid Music",e->stopAll())));
        deck.add(flow(
            btn("● Record Whole Mix (bounce)",e->startWholeMix()),
            capturingMix?btn("■ Stop — Save Whole Mix",e->stopWholeMix()):lab(""),
            tog("Loop Preview: "+(loopPreview?"On":"Off"),loopPreview,on->{loopPreview=on; refreshAll();
                status(on?"Loop Preview on: Play Vocal With Effect loops until ■ Stop Vocals."
                         :"Loop Preview off.");}),
            tog("Hear Original: "+(hearOriginal?"On":"Off"),hearOriginal,on->{
                hearOriginal=on; session.setVocalBypass(on); refreshAll();
                status(on?"Hearing your original recording, no effect — live, while it plays."
                         :"Effect back on — heard right away.");})));
        root.add(deck);
        root.add(vocalMusicMatchPanel(t));
        root.add(vocalClipEditPanel(t,()->{selTrack=idx; vocalPanelRow=idx; changed();}));
        // Row itself.
        JPanel rowBox=section("This row — "+t.getName());
        rowBox.add(sliderRow(t.getName()+" volume",0,1.5,t.getVolume(),v->t.setVolume((float)v)));
        rowBox.add(sliderRow(t.getName()+" pan (left–right)",-1,1,t.getPan(),v->t.setPan((float)v)));
        rowBox.add(sliderRow(t.getName()+" timing offset ms (next play)",-2000,2000,t.getOffsetMs(),v->t.setOffsetMs(v)));
        rowBox.add(sliderRow(t.getName()+" speed × (next play, pitch kept)",0.5,2,t.getSpeed(),v->t.setSpeed(v)));
        rowBox.add(flow(tog("Mute this row",t.getMute(),on->{t.setMute(on); autosave();}),
            tog("Solo this row",t.getSolo(),on->{t.setSolo(on); autosave();}),
            btn("✏ Rename Row",e->{String n=ask("Name for this vocal row:",t.getName());
                if(n!=null){pushUndo(); VocalGridRows.INSTANCE.renameRow(project,idx,n); changed();}}),
            btn("Duplicate Row",e->{pushUndo(); int d=VocalGridRows.INSTANCE.duplicateRow(project,idx);
                if(d>=0){selTrack=d; vocalPanelRow=d; changed();}}),
            btn("Sync — Align This Row",e->{pushUndo(); TrackMix.INSTANCE.alignAll(project); changed();
                status("Tracks aligned.");}),
            btn("Remove Row",e->removeVocalRow(idx))));
        root.add(rowBox);
        root.add(vocalStackPanel(t,()->{selTrack=idx; vocalPanelRow=idx; changed();}));
        // Preset + shape, for the layer being edited.
        JPanel presetBox=section("Layer "+(selVocalLayer+1)+" preset — all 57 + your saved versions, for "+t.getName());
        presetBox.add(lab("Picking a preset here changes only layer "+(selVocalLayer+1)
            +". To stack another preset on top, use ＋ Add Preset As Layer above."));
        presetBox.add(flow(lab("Preset for layer "+(selVocalLayer+1)+":"),
            combo(presetNames(),selLayer(t).getPreset().ordinal(),i->{
            pushUndo(); VocalPreset vp=VocalPreset.values()[i];
            VocalStack.INSTANCE.replaceLayer(t,selVocalLayer,vp,VocalChain.INSTANCE.paramsFor(vp));
            VocalStack.INSTANCE.syncToClips(project,t);
            selTrack=idx; changed(); previewVocal();
            status(vp.getDisplayName()+" is now layer "+(selVocalLayer+1)+" on "+t.getName()
                +" — heard right away. Adjust Pitch + Tone while it plays.");})));
        JPanel userPresets=flow(lab("My saved versions:"));
        if(project.getUserVocalPresets().isEmpty()) userPresets.add(lab("none yet — Save My Version keeps this sound."));
        for(UserVocalPreset uv:new ArrayList<>(project.getUserVocalPresets())){
            userPresets.add(btn(uv.getName()+" (replace layer "+(selVocalLayer+1)+")",e->{pushUndo();
                if(!VocalStack.INSTANCE.replaceLayer(t,selVocalLayer,uv)){
                    status("Not enough layer room for that saved version."); return; }
                VocalStack.INSTANCE.syncToClips(project,t);
                selTrack=idx; changed(); previewVocal(); status(uv.getName()+" on "+t.getName()+".");}));
            userPresets.add(smallBtn("＋ "+uv.getName()+" as layer",e->{pushUndo();
                int at=VocalStack.INSTANCE.addUserPreset(t,uv);
                if(at<0){ status("Not enough layer room (most is "+VocalStack.MAX_LAYERS+")."); return; }
                selVocalLayer=at; VocalStack.INSTANCE.syncToClips(project,t);
                selTrack=idx; changed(); previewVocal();
                status(uv.getName()+" added as layer "+(at+1)+".");}));
            userPresets.add(smallBtn("🗑 Delete "+uv.getName(),e->{
                if(confirm("Delete saved preset \""+uv.getName()+"\"?")){
                    pushUndo(); project.getUserVocalPresets().remove(uv); changed();
                    status("Deleted saved preset "+uv.getName()+".");}}));
        }
        presetBox.add(userPresets);
        presetBox.add(sliderRow("Pitch (semitones)",-12,12,pp.getPitchShift(),v->{pp.setPitchShift(v); syncClipParams(t);}));
        presetBox.add(sliderRow("Tone (dark–bright)",-1,1,pp.getToneEq(),v->{pp.setToneEq((float)v); syncClipParams(t);}));
        presetBox.add(sliderRow("Cluster (pitch-cluster voices)",0,1,pp.getCluster(),v->{pp.setCluster((float)v); syncClipParams(t);}));
        presetBox.add(sliderRow("Monster (octave-down layer)",0,1,pp.getMonster(),v->{pp.setMonster((float)v); syncClipParams(t);}));
        presetBox.add(sliderRow("Grit (saturation)",0,1,pp.getGrit(),v->{pp.setGrit((float)v); syncClipParams(t);}));
        presetBox.add(sliderRow("Metal (ring mod + crush)",0,1,pp.getMetal(),v->{pp.setMetal((float)v); syncClipParams(t);}));
        presetBox.add(sliderRow("Space / Reverb (echo + reverb)",0,1,pp.getSpace(),v->{pp.setSpace((float)v); syncClipParams(t);}));
        presetBox.add(sliderRow("Words (clean blend)",0,1,pp.getWords(),v->{pp.setWords((float)v); syncClipParams(t);}));
        presetBox.add(sliderRow("Distortion amount",0,1,pp.getDistortionAmount(),v->{pp.setDistortionAmount((float)v); syncClipParams(t);}));
        presetBox.add(flow(lab("Distortion kind:"),combo(
            Arrays.stream(DistortionType.values()).map(DistortionType::getDisplayName).toArray(String[]::new),
            pp.getDistortionType().ordinal(),i->{pp.setDistortionType(DistortionType.values()[i]); syncClipParams(t);})));
        JPanel macroBtns=flow(lab("Macros (one tap, live):"));
        String[][] macroDefs={{"Cluster","cluster"},{"Monster","monster"},{"Grit","grit"},{"Metal","metal"},{"Space","space"},{"Words","words"}};
        for(String[] md:macroDefs) macroBtns.add(btn(md[0],e->{pushUndo(); applyMacro(selParams(t),md[1]);
            syncClipParams(t); changed(); selTrack=idx; previewVocal();}));
        presetBox.add(macroBtns);
        presetBox.add(flow(
            btn("Reset This Layer To Its Preset",e->{pushUndo();
                VocalEffectLayer layer=selLayer(t);
                VocalStack.INSTANCE.replaceLayer(t,selVocalLayer,layer.getPreset(),
                    VocalChain.INSTANCE.paramsFor(layer.getPreset()));
                VocalStack.INSTANCE.syncToClips(project,t);
                changed(); status("Layer "+(selVocalLayer+1)+" back to plain "
                    +layer.getPreset().getDisplayName()+". Other layers untouched.");}),
            btn("↩ Undo Voice Changes",e->undo())));
        root.add(presetBox);
        // The whole Vocal Rack.
        root.add(vocalRackPanel(t));
        // Takes on this row.
        JPanel takesBox=section("Takes / blocks on "+t.getName());
        List<VocalClip> takes=TrackMix.INSTANCE.takesOn(project,t.getId());
        if(takes.isEmpty()) takesBox.add(lab("No blocks on this row yet. Choose the row and record — it lands at the playhead / chosen square."));
        for(VocalClip c:takes){
            float[] a=vocalAudio.get(c.getFileName());
            takesBox.add(flow(lab(c.getFileName().replace(".wav","")
                    +(a==null?"":" "+String.format("%.1fs",a.length/48000.0))
                    +" — step "+((int)c.startStep(project.getStepsPerBar())+1)
                    +", "+Math.round(vocalBlockDuration(c))+" steps"),
                btn("▶ Play",e->previewClip(c)),
                btn("Use This Take",e->{pushUndo(); TrackMix.INSTANCE.useThisTake(project,c); changed();}),
                tog("Mute",c.getMute(),on->{c.setMute(on); autosave();}),
                tog("Solo",c.getSolo(),on->{c.setSolo(on); autosave();}),
                btn("✏ Rename",e->renameClip(c)),
                btn("Move To Chosen Square",e->{pushUndo();
                    if(VocalGridRows.INSTANCE.moveBlock(project,c,idx,selStep)){
                        selVocalClip=c; changed(); status("Block moved to step "+(selStep+1)+".");}}),
                btn("Remove Block",e->{if(confirm("Remove this vocal block? Undo can bring it back.")){
                    pushUndo(); VocalGridRows.INSTANCE.removeBlock(project,c);
                    if(selVocalClip==c) selVocalClip=null; changed();}})));
            takesBox.add(sliderRow(c.getFileName()+" volume",0,1.5,c.getVolume(),v->c.setVolume((float)v)));
            takesBox.add(sliderRow(c.getFileName()+" start bar",0,255,c.getStartBar(),v->c.setStartBar((int)Math.round(v))));
            takesBox.add(sliderRow(c.getFileName()+" start step in bar",0,project.getStepsPerBar()-1,c.getStartStepOffset(),v->c.setStartStepOffset(Math.round(v))));
            takesBox.add(sliderRow(c.getFileName()+" block length steps",1,256,Math.max(1,vocalBlockDuration(c)),v->c.setDurationSteps(Math.round(v))));
            takesBox.add(sliderRow(c.getFileName()+" trim start (seconds)",0,60,c.getTrimStartSec(),v->c.setTrimStartSec(v)));
            takesBox.add(sliderRow(c.getFileName()+" trim end (seconds, 0 = whole take)",0,60,
                c.getTrimEndSec()>c.getTrimStartSec()?c.getTrimEndSec():0,
                v->c.setTrimEndSec(v<=0?-1:v)));
        }
        takesBox.add(flow(btn("▶ Hear All Takes On \""+t.getName()+"\" Again",e->hearAllTakes(t))));
        root.add(takesBox);
        // Save / library / safety / timing.
        JPanel saveBox=section("Save, library, safety — "+t.getName());
        saveBox.add(flow(
            btn("✔ Apply / Bake Stack — new copy, original kept",e->saveVocalsThisWay(t)),
            btn("Save My Version",e->saveMyVersion(t)),
            btn("My Vocals",e->myVocalsDialog(t)),
            btn("Load Voice File…",e->importAny("vocal")),
            btn("Voice safety",e->voiceSafety())));
        saveBox.add(sliderRow("Vocal starts at bar",0,255,vocalStartsAtBar,v->vocalStartsAtBar=(int)Math.round(v)));
        saveBox.add(flow(btn("Add Vocal to Song",e->addVocalToSong(t)),
            lab("Puts the chosen/latest take on "+t.getName()+" at that bar with this row's sound.")));
        saveBox.add(sliderRow("Latency calibration ms",-500,500,project.getVocalLatencyMs(),v->project.setVocalLatencyMs(v)));
        saveBox.add(flow(btn("Close Panel",e->{vocalPanelOpen=false; refreshAll(); status("Vocal panel closed.");}),
            lab("Same controls on the Vocals tab — change it in either place, it is changed in both.")));
        root.add(saveBox);
        return root;
    }
    /**
     * Shape Sound for one music row, one click from the grid:
     * every per-sound effect for that row in a non-modal dialog
     * over the grid. Sliders are live — heard on the next notes
     * while it plays, no Apply, no restart, scroll stays put.
     */
    void shapeDialog(int rowIdx){
        Pattern pat=pattern();
        if(rowIdx<0||rowIdx>=pat.getChannels().size()) return;
        selRow=rowIdx; vocalRowSelected=false;
        Channel c=pat.getChannels().get(rowIdx);
        JDialog dialog=new JDialog(frame,"🎛 Shape Sound — "+c.displayName(),false);
        JPanel root=vbox();
        root.add(head("Shape Sound — "+c.displayName()+" (row "+(rowIdx+1)+")"));
        root.add(lab("Every effect for this sound, one click from the grid. Play the grid and move sliders — heard on the next notes, no Apply, no restart. ★ blocks keep their own tweak on top."));
        root.add(flow(
            btn("▶ Play Grid",e->playPattern(true)),
            btn("▶ Hear This Sound",e->{session.liveNoteOn(c.getInstrument(),c.getInstrument().getDefaultMidi(),0.9f,rowIdx); startAudio();}),
            btn("Sound ▾ (all 109)",e->{dialog.dispose(); instrumentPicker(rowIdx,false);}),
            btn("Load My Own Sample For This Row…",e->importAny("sample")),
            btn("Close",e->dialog.dispose())));
        root.add(shapePanel(c));
        if(c.getSampleFileName()!=null)
            root.add(sliderRow("My sample root note (MIDI)",24,96,c.getSampleRootMidi(),
                v->c.setSampleRootMidi((int)Math.round(v))));
        JPanel fx=section("Effects — "+c.displayName());
        fx.add(sliderRow("EQ low",-1,1,c.getEqLow(),v->c.setEqLow((float)v)));
        fx.add(sliderRow("EQ mid",-1,1,c.getEqMid(),v->c.setEqMid((float)v)));
        fx.add(sliderRow("EQ high",-1,1,c.getEqHigh(),v->c.setEqHigh((float)v)));
        fx.add(sliderRow("Compressor",0,1,c.getCompAmount(),v->c.setCompAmount((float)v)));
        fx.add(flow(lab("Bus:"),combo(new String[]{"(none)","Drums","Bass","Music","Vocals","FX"},busIndex(c.getBus()),
            i->{c.setBus(new String[]{"","Drums","Bass","Music","Vocals","FX"}[i]); autosave();}),
            tog("Mute this row",c.getMute(),on->{c.setMute(on); autosave();}),
            tog("Solo this row",c.getSolo(),on->{c.setSolo(on); autosave();})));
        root.add(fx);
        JPanel presets=section("Sound presets + My Sounds — "+c.displayName());
        JPanel presetFlow=flow();
        for(UserSoundPreset preset:SoundPresets.INSTANCE.forInstrument(c.getInstrument()))
            presetFlow.add(btn(preset.getName(),e->{pushUndo(); preset.applyTo(c); changed();
                dialog.dispose(); shapeDialog(rowIdx); status(preset.getName()+" on "+c.displayName()+".");}));
        for(UserSoundPreset preset:project.getUserSoundPresets())
            presetFlow.add(btn(preset.getName()+" — "+preset.getInstrument().getDisplayName(),
                e->{pushUndo(); preset.applyTo(c); changed(); dialog.dispose(); shapeDialog(rowIdx);}));
        if(presetFlow.getComponentCount()==0) presetFlow.add(lab("No presets for this sound yet."));
        presets.add(presetFlow);
        presets.add(flow(
            btn("Save This Sound (My Sounds)",e->{String n=ask("Name this sound:",c.displayName()+" sound");
                if(n!=null){pushUndo(); project.getUserSoundPresets().add(UserSoundPreset.Companion.fromChannel(n,c));
                    changed(); status(n+" saved in My Sounds.");}}),
            btn("Copy This Sound",e->{shapeClipboard=UserSoundPreset.Companion.fromChannel("copied",c); status("Sound copied.");}),
            btn("Paste Sound",e->{if(shapeClipboard!=null){pushUndo(); shapeClipboard.applyTo(c); changed();
                dialog.dispose(); shapeDialog(rowIdx);}}),
            btn("Reset Sound",e->{pushUndo(); c.setShape(new SoundShape()); changed();
                dialog.dispose(); shapeDialog(rowIdx);}),
            btn("Apply Main Sound To All Blocks (clear ★)",e->{
                if(confirm("Clear every block tweak on this row so all blocks follow the main sound?")){
                    pushUndo(); for(NoteEvent n:c.getNotes()) n.clearBlockAdjustments(); changed();}}),
            btn("Close",e->dialog.dispose())));
        root.add(presets);
        dialog.setContentPane(scroll(root));
        dialog.setSize(820,900); dialog.setLocationRelativeTo(frame); dialog.setVisible(true);
    }
    void vocalAdjustDialog(int rowIdx){
        VocalGridRows.INSTANCE.ensure(project);
        if(rowIdx<0||rowIdx>=project.getVocalTracks().size()) return;
        selTrack=rowIdx; vocalRowSelected=true;
        VocalTrack t=project.getVocalTracks().get(rowIdx);
        JDialog dialog=new JDialog(frame,"Adjust vocal row — "+t.getName(),false);
        JPanel root=vbox();
        root.add(head("Adjust "+t.getName()+" — this row's own vocal boxes"));
        root.add(lab("Everything here shapes only this row. Play it and adjust while listening; the original recording never changes."));
        root.add(flow(
            btn("▶ Play This Row With Grid",e->{session.setPatternVocalTrackId(t.getId());
                session.setPatternVocals(true); session.setMode(PlayMode.PATTERN);
                session.clearAuditionOverrides(); session.seekStep(0); startAudio();
                status("Playing "+t.getName()+" with the grid. Adjust while it plays.");}),
            btn("▶ Preview Take",e->{selTrack=rowIdx; previewVocal();}),
            btn("■ Stop Vocals",e->{session.stopVocalPlaybacks(); status("Vocals stopped — music keeps playing.");}),
            btn("✔ Apply / Bake Stack — new copy, original kept",e->saveVocalsThisWay(t)),
            btn("My Vocals",e->myVocalsDialog(t)),
            btn("✏ Rename Row",e->{String n=ask("Name for this vocal row:",t.getName());
                if(n!=null){pushUndo(); VocalGridRows.INSTANCE.renameRow(project,rowIdx,n);
                    dialog.dispose(); changed(); vocalAdjustDialog(rowIdx);}}),
            btn("Close",e->dialog.dispose())));
        root.add(sliderRow(t.getName()+" volume",0,1.5,t.getVolume(),v->t.setVolume((float)v)));
        root.add(sliderRow(t.getName()+" pan (left–right)",-1,1,t.getPan(),v->t.setPan((float)v)));
        root.add(flow(tog("Mute this row",t.getMute(),on->{t.setMute(on); autosave();}),
            tog("Solo this row",t.getSolo(),on->{t.setSolo(on); autosave();})));
        root.add(vocalClipEditPanel(t,()->{dialog.dispose(); changed(); vocalAdjustDialog(rowIdx);}));
        root.add(vocalStackPanel(t,()->{dialog.dispose(); changed(); vocalAdjustDialog(rowIdx);}));
        JPanel presetBox=section("Layer "+(selVocalLayer+1)+" preset — all 57, for "+t.getName());
        presetBox.add(flow(lab("Preset for layer "+(selVocalLayer+1)+":"),
            combo(presetNames(),selLayer(t).getPreset().ordinal(),i->{
            pushUndo(); VocalPreset vp=VocalPreset.values()[i];
            VocalStack.INSTANCE.replaceLayer(t,selVocalLayer,vp,VocalChain.INSTANCE.paramsFor(vp));
            syncClipParams(t);
            dialog.dispose(); changed(); vocalAdjustDialog(rowIdx); previewVocal();
            status(vp.getDisplayName()+" is layer "+(selVocalLayer+1)+" on "+t.getName()
                +". Adjust Pitch + Tone while it plays.");})));
        VocalParams pp=selParams(t);
        presetBox.add(sliderRow("Pitch (semitones)",-12,12,pp.getPitchShift(),v->{pp.setPitchShift(v); syncClipParams(t);}));
        presetBox.add(sliderRow("Tone (dark–bright)",-1,1,pp.getToneEq(),v->{pp.setToneEq((float)v); syncClipParams(t);}));
        root.add(presetBox);
        JPanel macros=section("Macros — "+t.getName());
        macros.add(sliderRow("Cluster (pitch-cluster voices)",0,1,pp.getCluster(),v->{pp.setCluster((float)v); syncClipParams(t);}));
        macros.add(sliderRow("Monster (octave-down layer)",0,1,pp.getMonster(),v->{pp.setMonster((float)v); syncClipParams(t);}));
        macros.add(sliderRow("Grit (saturation)",0,1,pp.getGrit(),v->{pp.setGrit((float)v); syncClipParams(t);}));
        macros.add(sliderRow("Metal (ring mod + crush)",0,1,pp.getMetal(),v->{pp.setMetal((float)v); syncClipParams(t);}));
        macros.add(sliderRow("Space / Reverb (echo + reverb)",0,1,pp.getSpace(),v->{pp.setSpace((float)v); syncClipParams(t);}));
        macros.add(sliderRow("Words (clean blend)",0,1,pp.getWords(),v->{pp.setWords((float)v); syncClipParams(t);}));
        macros.add(sliderRow("Distortion amount",0,1,pp.getDistortionAmount(),v->{pp.setDistortionAmount((float)v); syncClipParams(t);}));
        macros.add(flow(lab("Distortion kind:"),combo(
            java.util.Arrays.stream(DistortionType.values()).map(DistortionType::getDisplayName).toArray(String[]::new),
            pp.getDistortionType().ordinal(),i->{pp.setDistortionType(DistortionType.values()[i]); syncClipParams(t);})));
        root.add(macros);
        root.add(vocalRackPanel(t));
        root.add(flow(btn("✔ Apply / Bake Stack — new copy, original kept",e->saveVocalsThisWay(t)),
            btn("Save My Version",e->saveMyVersion(t)),
            btn("🎛 Full Panel On Grid",e->{dialog.dispose(); vocalPanelOpen=true;
                vocalPanelRow=rowIdx; selTrack=rowIdx; tabs.setSelectedIndex(TAB_PATTERN); refreshAll();}),
            btn("My Vocals",e->myVocalsDialog(t)),
            btn("Full Vocal Rack (Vocals tab)",e->{selTrack=rowIdx; dialog.dispose(); tabs.setSelectedIndex(TAB_VOCALS);}),
            btn("Close",e->dialog.dispose())));
        JScrollPane sp=scroll(root); dialog.setContentPane(sp);
        dialog.setSize(780,860); dialog.setLocationRelativeTo(frame); dialog.setVisible(true);
    }
    /** My Vocals for one row: every block on it, preview/remove. */
    void myVocalsDialog(VocalTrack t){
        JDialog dialog=new JDialog(frame,"My Vocals — "+t.getName(),false);
        JPanel root=vbox();
        root.add(head("My Vocals — blocks on "+t.getName()));
        java.util.List<VocalClip> takes=TrackMix.INSTANCE.takesOn(project,t.getId());
        if(takes.isEmpty()) root.add(lab("No blocks on this row yet. Choose the row on the grid and record — it lands at the playhead / chosen square."));
        for(VocalClip c:takes){
            float[] a=vocalAudio.get(c.getFileName());
            root.add(flow(lab(c.getFileName().replace(".wav","")
                    +(a==null?"":" "+String.format("%.1fs",a.length/48000.0))
                    +" — step "+((int)c.startStep(project.getStepsPerBar())+1)
                    +", "+Math.round(vocalBlockDuration(c))+" steps"),
                btn("▶ Preview",e->previewClip(c)),
                btn("Use This Take",e->{pushUndo(); TrackMix.INSTANCE.useThisTake(project,c); changed();}),
                tog("Mute",c.getMute(),on->{c.setMute(on); autosave();}),
                btn("Remove Block",e->{if(confirm("Remove this vocal block? Undo can bring it back.")){
                    pushUndo(); VocalGridRows.INSTANCE.removeBlock(project,c);
                    if(selVocalClip==c) selVocalClip=null;
                    dialog.dispose(); changed(); myVocalsDialog(t);}})));
        }
        root.add(flow(btn("Open Vocals Tab (all My Vocals)",e->{dialog.dispose(); tabs.setSelectedIndex(TAB_VOCALS);}),
            btn("Close",e->dialog.dispose())));
        dialog.setContentPane(scroll(root));
        dialog.setSize(760,520); dialog.setLocationRelativeTo(frame); dialog.setVisible(true);
    }
    JPanel vocalsTab(){
        JPanel root=vbox(); VocalTrack t=track();
        root.add(head("Vocals — record, monster presets, adjust while listening"));
        JPanel rec=section("Record");
        rec.add(hearMyselfPanel(t));
        rec.add(flow(btn("● Record Vocals Alone (NO music)",e->startMic("vocalAlone")),
            btn("● Record Over Music",e->startMic("vocalOver")),
            btn("● Record Whole Mix (bounce)",e->startWholeMix()),
            micRecording?btn("■ Stop — Keep This Take",e->stopMic()):lab(""),
            capturingMix?btn("■ Stop — Save Whole Mix",e->stopWholeMix()):lab("")));
        rec.add(flow(tog("Alone count-in clicks",vocalAloneCountIn,on->vocalAloneCountIn=on),
            tog("Alone metronome clicks",vocalAloneMetronome,on->vocalAloneMetronome=on),
            tog("Over-music count-in",vocalOverCountIn,on->vocalOverCountIn=on),
            lab("Record onto:"),combo(trackNames(),selTrack,i->{selTrack=i; refreshAll();}),
            btn("＋ Add Vocal Row",e->{pushUndo(); selTrack=VocalGridRows.INSTANCE.addRow(project,null); vocalRowSelected=true; changed();}),
            btn("Duplicate Vocal Row",e->{pushUndo(); int idx=VocalGridRows.INSTANCE.duplicateRow(project,selTrack);
                if(idx>=0){selTrack=idx; vocalRowSelected=true; changed();}})));
        root.add(rec);
        JPanel play=section("Play");
        play.add(flow(btn("▶ Play Both",e->playBoth()),btn("▶ Just Vocals",e->playJustVocals()),btn("▶ Just Music",e->playJustMusic()),
            btn("▶ Play Vocals (with grid music)",e->playPattern(true)),
            btn("■ Stop Vocals",e->{session.stopVocalPlaybacks(); status("Vocals stopped. Music keeps playing; pattern unchanged.");}),
            btn("■ Stop Vocals + Grid Music",e->stopAll()),
            btn("🎹 Make Music Over Vocal",e->makeMusicOverVocal())));
        root.add(play);
        root.add(vocalMusicMatchPanel(t));
        root.add(vocalClipEditPanel(t,()->changed()));
        JPanel tracks=section("Vocal rows — the same rows as the Pattern grid, each adjusted its own way");
        for(int i=0;i<project.getVocalTracks().size();i++){ VocalTrack vt=project.getVocalTracks().get(i); final int idx=i;
            JPanel row=flow(btn((i==selTrack?"▶ ":"")+(i+1)+". "+vt.getName(),e->{selTrack=idx; refreshAll();}),
                btn("▶ Play Track "+(i+1),e->{session.setPatternVocalTrackId(vt.getId()); playPattern(true);}),
                tog("Mute",vt.getMute(),on->{vt.setMute(on); autosave();}),
                tog("Solo",vt.getSolo(),on->{vt.setSolo(on); autosave();}),
                btn("✏ Rename",e->{String n=ask("Rename vocal track:",vt.getName()); if(n!=null){pushUndo(); vt.setName(n); changed();}}),
                btn("Adjust",e->vocalAdjustDialog(idx)),
                btn("Remove Row",e->removeVocalRow(idx)));
            tracks.add(row);
            tracks.add(sliderRow(vt.getName()+" volume",0,1.5,vt.getVolume(),v->vt.setVolume((float)v)));
            tracks.add(sliderRow(vt.getName()+" pan",-1,1,vt.getPan(),v->vt.setPan((float)v)));
            tracks.add(sliderRow(vt.getName()+" timing offset ms",-2000,2000,vt.getOffsetMs(),v->vt.setOffsetMs(v)));
            tracks.add(sliderRow(vt.getName()+" speed ×",0.5,2,vt.getSpeed(),v->vt.setSpeed(v)));
        }
        tracks.add(flow(btn("Sync — Align All Tracks",e->{pushUndo(); int n=TrackMix.INSTANCE.alignAll(project); changed(); status("Aligned "+n+" tracks.");}),
            btn("Layer All Takes On Chosen Track",e->{pushUndo(); int n=TrackMix.INSTANCE.layerAllTakes(project,t.getId()); changed(); status(n+" takes layered.");})));
        root.add(tracks);
        root.add(vocalStackPanel(t,()->changed()));
        JPanel preset=section("Layer "+(selVocalLayer+1)+" preset — "+t.getName()
            +" (57 presets; picking one changes only this layer)");
        JPanel grid=new JPanel(new GridLayout(0,4,6,6)); grid.setBackground(bg);
        for(VocalPreset vp:VocalPreset.values())
            grid.add(btn((vp==selLayer(t).getPreset()?"▶ ":"")+vp.getDisplayName(),e->{pushUndo();
                VocalStack.INSTANCE.replaceLayer(t,selVocalLayer,vp,VocalChain.INSTANCE.paramsFor(vp));
                VocalStack.INSTANCE.syncToClips(project,t);
                changed(); previewVocal();
                status(vp.getDisplayName()+" is layer "+(selVocalLayer+1)+" on "+t.getName()
                    +". Adjust Pitch + Tone below while it plays.");}));
        preset.add(grid);
        VocalParams pp=selParams(t);
        preset.add(sliderRow("Pitch (semitones)",-12,12,pp.getPitchShift(),v->{pp.setPitchShift(v); syncClipParams(t);}));
        preset.add(sliderRow("Tone (dark–bright)",-1,1,pp.getToneEq(),v->{pp.setToneEq((float)v); syncClipParams(t);}));
        preset.add(flow(lab("Macros:")));
        JPanel macros=flow();
        String[][] macroDefs={{"Cluster","cluster"},{"Monster","monster"},{"Grit","grit"},{"Metal","metal"},{"Space","space"},{"Words","words"}};
        for(String[] md:macroDefs) macros.add(btn(md[0],e->{pushUndo(); applyMacro(pp,md[1]); syncClipParams(t); changed(); previewVocal();}));
        preset.add(macros);
        preset.add(lab(GridVocalPanel.INSTANCE.presetDescription(selLayer(t).getPreset())));
        preset.add(flow(btn("▶ Play Vocal With Effect (adjust while listening)",e->previewVocal()),
            btn("■ Stop Vocals",e->session.stopVocalPlaybacks()),
            tog("Loop Preview: "+(loopPreview?"On":"Off"),loopPreview,on->{loopPreview=on; refreshAll();}),
            tog("Hear Original: "+(hearOriginal?"On":"Off"),hearOriginal,on->{
                hearOriginal=on; session.setVocalBypass(on); refreshAll();
                status(on?"Hearing your original recording, no effect.":"Effect back on.");}),
            btn("✔ Apply / Bake Stack — new copy, original kept",e->saveVocalsThisWay()),
            btn("Save My Version",e->saveMyVersion(t)),
            btn("Voice safety",e->voiceSafety())));
        for(UserVocalPreset uv:new ArrayList<>(project.getUserVocalPresets()))
            preset.add(flow(btn(uv.getName()+" (replace layer "+(selVocalLayer+1)+")",e->{pushUndo();
                    if(!VocalStack.INSTANCE.replaceLayer(t,selVocalLayer,uv)){
                        status("Not enough layer room for that saved version."); return; }
                    syncClipParams(t); changed(); previewVocal();}),
                smallBtn("＋ "+uv.getName()+" as layer",e->{pushUndo();
                    int at=VocalStack.INSTANCE.addUserPreset(t,uv);
                    if(at<0){ status("Not enough layer room (most is "+VocalStack.MAX_LAYERS+")."); return; }
                    selVocalLayer=at; syncClipParams(t); changed(); previewVocal();
                    status(uv.getName()+" added as layer "+(at+1)+".");}),
                smallBtn("🗑 Delete "+uv.getName(),e->{
                    if(confirm("Delete saved preset \""+uv.getName()+"\"?")){
                        pushUndo(); project.getUserVocalPresets().remove(uv); changed();}})));
        root.add(preset);
        root.add(vocalRackPanel(t));
        root.add(myVocalsPanel());
        JPanel misc=section("More vocal tools");
        misc.add(sliderRow("Latency calibration ms",-500,500,project.getVocalLatencyMs(),v->project.setVocalLatencyMs(v)));
        misc.add(flow(btn("Load Vocal Audio…",e->importAny("vocal")),
            btn("Export Mix WAV",e->exportWav()),btn("Export Stems ZIP",e->exportStems())));
        root.add(misc);
        return root;
    }
    String[] trackNames(){ return project.getVocalTracks().stream().map(VocalTrack::getName).toArray(String[]::new); }
    void syncClipParams(VocalTrack t){ VocalStack.INSTANCE.syncToClips(project,t); autosave(); }
    void applyMacro(VocalParams p,String which){
        switch(which){ case "cluster"->p.setCluster(Math.min(1,p.getCluster()+0.25f));
            case "monster"->{p.setMonster(Math.min(1,p.getMonster()+0.3f)); p.setPitchShift(Math.max(-12,p.getPitchShift()-2));}
            case "grit"->p.setGrit(Math.min(1,p.getGrit()+0.3f));
            case "metal"->p.setMetal(Math.min(1,p.getMetal()+0.3f));
            case "space"->p.setSpace(Math.min(1,p.getSpace()+0.3f));
            case "words"->p.setWords(Math.min(1,p.getWords()+0.3f)); }
    }
    JPanel vocalRackPanel(VocalTrack t){
        VocalEffectLayer rackLayer=selLayer(t);
        JPanel p=section("Vocal rack — layer "+(selVocalLayer+1)+" ("+rackLayer.getName()
            +"), every adjustment live while listening");
        VocalParams q=rackLayer.getParams();
        p.add(sliderRow("Pitch (semitones)",-12,12,q.getPitchShift(),v->{q.setPitchShift(v); syncClipParams(t);}));
        p.add(sliderRow("Formant shift",-12,12,q.getFormantShift(),v->{q.setFormantShift(v); syncClipParams(t);}));
        p.add(sliderRow("Cluster (pitch-cluster voices)",0,1,q.getCluster(),v->{q.setCluster((float)v); syncClipParams(t);}));
        p.add(sliderRow("Monster (octave-down layer)",0,1,q.getMonster(),v->{q.setMonster((float)v); syncClipParams(t);}));
        p.add(sliderRow("Grit (saturation)",0,1,q.getGrit(),v->{q.setGrit((float)v); syncClipParams(t);}));
        p.add(sliderRow("Metal (ring mod + crush)",0,1,q.getMetal(),v->{q.setMetal((float)v); syncClipParams(t);}));
        p.add(sliderRow("Space (echo + reverb)",0,1,q.getSpace(),v->{q.setSpace((float)v); syncClipParams(t);}));
        p.add(sliderRow("Words (clean blend)",0,1,q.getWords(),v->{q.setWords((float)v); syncClipParams(t);}));
        p.add(lab("Each effect its own knob (1 = as the preset sounds, 0 = off, 2 = double):"));
        p.add(sliderRow("Chorus amount",0,2,q.getChorusAmount(),v->{q.setChorusAmount((float)v); syncClipParams(t);}));
        p.add(sliderRow("Delay / echo amount",0,2,q.getDelayAmount(),v->{q.setDelayAmount((float)v); syncClipParams(t);}));
        p.add(sliderRow("Reverb amount",0,2,q.getReverbAmount(),v->{q.setReverbAmount((float)v); syncClipParams(t);}));
        p.add(sliderRow("Ring mod amount",0,2,q.getRingModAmount(),v->{q.setRingModAmount((float)v); syncClipParams(t);}));
        p.add(sliderRow("Bitcrush amount",0,2,q.getBitcrushAmount(),v->{q.setBitcrushAmount((float)v); syncClipParams(t);}));
        p.add(sliderRow("Distortion amount",0,1,q.getDistortionAmount(),v->{q.setDistortionAmount((float)v); syncClipParams(t);}));
        p.add(flow(lab("Distortion kind:"),combo(Arrays.stream(DistortionType.values()).map(DistortionType::getDisplayName).toArray(String[]::new),
            q.getDistortionType().ordinal(),i->{q.setDistortionType(DistortionType.values()[i]); syncClipParams(t);})));
        p.add(lab("Pitch correction — snap singing to the key/scale (this layer, live):"));
        p.add(sliderRow("Correction strength (snap amount)",0,1,q.getCorrectionStrength(),v->{q.setCorrectionStrength((float)v); syncClipParams(t);}));
        p.add(sliderRow("Correction speed (0 natural – 1 hard snap)",0,1,q.getCorrectionSpeed(),v->{q.setCorrectionSpeed((float)v); syncClipParams(t);}));
        String[] scaleNames=StudioTools.INSTANCE.getCORRECTION_SCALES().toArray(new String[0]);
        int scaleIdx=java.util.Arrays.asList(scaleNames).indexOf(
            q.getCorrectionScale().isEmpty()?(q.getCorrectionMinor()?"Minor":"Major"):q.getCorrectionScale());
        p.add(flow(lab("Correction key:"),combo(new String[]{"C","C#","D","D#","E","F","F#","G","G#","A","A#","B"},q.getCorrectionKey(),i->{q.setCorrectionKey(i); syncClipParams(t);}),
            lab("Scale:"),combo(scaleNames,Math.max(0,scaleIdx),i->{
                q.setCorrectionScale(scaleNames[i]);
                q.setCorrectionMinor(scaleNames[i].contains("Minor")||scaleNames[i].equals("Dorian")
                    ||scaleNames[i].equals("Phrygian"));
                syncClipParams(t);}),
            tog("Formant keep (voice keeps its body)",q.getFormantKeep(),
                on->{q.setFormantKeep(on); syncClipParams(t);})));
        JPanel corrPresets=flow(lab("Correction preset:"));
        for(kotlin.Triple<String,Float,Float> cp:GridVocalPanel.INSTANCE.getCORRECTION_PRESETS())
            corrPresets.add(btn(cp.getFirst(),e->{pushUndo();
                q.setCorrectionStrength(cp.getSecond()); q.setCorrectionSpeed(cp.getThird());
                syncClipParams(t); changed();
                status("Pitch Correction preset: "+cp.getFirst()+" — heard right away.");}));
        p.add(corrPresets);
        JPanel cleanupPresets=flow(lab("Cleanup EQ preset:"));
        for(kotlin.Pair<String,Float> eq:GridVocalPanel.INSTANCE.getCLEANUP_EQ_PRESETS())
            cleanupPresets.add(btn(eq.getFirst(),e->{pushUndo();
                q.setToneEq(eq.getSecond()); syncClipParams(t); changed();
                status("Cleanup EQ preset: "+eq.getFirst()+" — heard right away.");}));
        p.add(cleanupPresets);
        p.add(sliderRow("Harmonizer",0,1,q.getHarmonizer(),v->{q.setHarmonizer((float)v); syncClipParams(t);}));
        p.add(sliderRow("Flanger",0,1,q.getFlanger(),v->{q.setFlanger((float)v); syncClipParams(t);}));
        p.add(sliderRow("Phaser",0,1,q.getPhaser(),v->{q.setPhaser((float)v); syncClipParams(t);}));
        p.add(sliderRow("Noise gate",0,1,q.getGateAmount(),v->{q.setGateAmount((float)v); syncClipParams(t);}));
        p.add(sliderRow("De-esser",0,1,q.getDeEss(),v->{q.setDeEss((float)v); syncClipParams(t);}));
        p.add(sliderRow("Breath reduce",0,1,q.getBreathReduce(),v->{q.setBreathReduce((float)v); syncClipParams(t);}));
        p.add(sliderRow("Hum remove",0,1,q.getHumRemove(),v->{q.setHumRemove((float)v); syncClipParams(t);}));
        p.add(sliderRow("Click reduce",0,1,q.getClickReduce(),v->{q.setClickReduce((float)v); syncClipParams(t);}));
        p.add(sliderRow("Telephone",0,1,q.getTelephone(),v->{q.setTelephone((float)v); syncClipParams(t);}));
        p.add(sliderRow("Megaphone",0,1,q.getMegaphone(),v->{q.setMegaphone((float)v); syncClipParams(t);}));
        p.add(sliderRow("Whisper enhance",0,1,q.getWhisperEnhance(),v->{q.setWhisperEnhance((float)v); syncClipParams(t);}));
        p.add(sliderRow("Growl enhance",0,1,q.getGrowlEnhance(),v->{q.setGrowlEnhance((float)v); syncClipParams(t);}));
        p.add(sliderRow("Stutter",0,1,q.getStutter(),v->{q.setStutter((float)v); syncClipParams(t);}));
        p.add(sliderRow("Vocoder",0,1,q.getVocoderAmount(),v->{q.setVocoderAmount((float)v); syncClipParams(t);}));
        p.add(flow(tog("Reverse vocal",q.getReverse(),on->{q.setReverse(on); syncClipParams(t);}),
            tog("Loudness normalize",q.getNormalize(),on->{q.setNormalize(on); syncClipParams(t);}),
            btn("Reset This Layer To Its Preset",e->{pushUndo();
                VocalEffectLayer layer=selLayer(t);
                VocalStack.INSTANCE.replaceLayer(t,selVocalLayer,layer.getPreset(),
                    VocalChain.INSTANCE.paramsFor(layer.getPreset()));
                syncClipParams(t); changed();})));
        return p;
    }
    JPanel myVocalsPanel(){
        JPanel p=section("My Vocals — every saved take");
        if(project.getVocalClips().isEmpty()) p.add(lab("No vocals saved yet. Record one first with ● Record Vocals Alone or ● Record Over Music."));
        for(int i=0;i<project.getVocalClips().size();i++){ VocalClip c=project.getVocalClips().get(i); final int idx=i;
            float[] a=vocalAudio.get(c.getFileName()); String len=a==null?"":String.format(" %.1fs",a.length/48000.0);
            p.add(flow(lab(c.getFileName().replace(".wav","")+len+" — "+trackForClip(c).getName()+", "+c.getPreset().getDisplayName()
                    +", step "+((int)c.startStep(project.getStepsPerBar())+1)+", "+Math.round(vocalBlockDuration(c))+" steps"),
                btn("▶ Preview",e->previewClip(c)),
                btn("✏ Rename",e->renameClip(c)),
                btn("Use This Take",e->{pushUndo(); TrackMix.INSTANCE.useThisTake(project,c); changed();}),
                tog("Mute",c.getMute(),on->{c.setMute(on); autosave();}),
                tog("Solo",c.getSolo(),on->{c.setSolo(on); autosave();}),
                btn("Export WAV",e->exportClip(c)),
                btn("Remove Block",e->{if(confirm("Remove this vocal block ("+c.getFileName()+")? Undo can bring it back.")){pushUndo(); project.getVocalClips().remove(idx); if(selVocalClip==c)selVocalClip=null; changed();}})));
            p.add(sliderRow(c.getFileName()+" volume",0,1.5,c.getVolume(),v->c.setVolume((float)v)));
            p.add(sliderRow(c.getFileName()+" start bar",0,255,c.getStartBar(),v->c.setStartBar((int)Math.round(v))));
            p.add(sliderRow(c.getFileName()+" start step in bar",0,project.getStepsPerBar()-1,c.getStartStepOffset(),v->c.setStartStepOffset(Math.round(v))));
            p.add(sliderRow(c.getFileName()+" block length steps",1,256,Math.max(1,vocalBlockDuration(c)),v->c.setDurationSteps(Math.round(v))));
        }
        return p;
    }
    void renameClip(VocalClip c){
        String n=ask("Rename this vocal:",c.getFileName().replace(".wav","")); if(n==null) return;
        // Chopped pieces share one recording: rename every piece
        // using it together, and never steal another take's name
        // (that would silence the other pieces / overwrite a take).
        String oldFile=c.getFileName();
        String file=VocalGridRows.INSTANCE.renameRecording(project,c,n,vocalAudio.keySet());
        if(file==null){ status("That name has no letters or numbers in it. Nothing renamed."); return; }
        if(file.equals(oldFile)){ status("That is already its name."); return; }
        pushUndo();
        float[] a=vocalAudio.remove(oldFile); if(a!=null){ vocalAudio.put(file,a); saveAudioFile("vocals",file,a,1); }
        changed(); status("Renamed to "+file.replace(".wav","")+" — every piece of that recording renamed with it.");
    }
    /** The audio of one piece as it sounds in the song: only its
     *  trimmed part of the recording, at its row's speed (pitch
     *  kept, exactly like playback), cut to its block length,
     *  fades applied. Preview, Bake and Export WAV all use this,
     *  so a piece on a 150% row bakes/exports at the length it
     *  plays, not the raw recording length. The recording
     *  itself is never changed. */
    float[] pieceAudio(VocalClip c,float[] a){
        int from=(int)Math.max(0,Math.min(a.length,Math.round(c.getTrimStartSec()*48000)));
        int to=c.getTrimEndSec()>c.getTrimStartSec()
            ? (int)Math.max(from,Math.min(a.length,Math.round(c.getTrimEndSec()*48000)))
            : a.length;
        double speed=Math.max(0.5,Math.min(1.5,trackForClip(c).getSpeed()));
        if(c.getDurationSteps()>0){
            int block=(int)Math.round(c.getDurationSteps()*48000*60.0/project.getBpm()/4.0*speed);
            to=Math.min(to,from+Math.max(0,block));
        }
        float[] piece=java.util.Arrays.copyOfRange(a,from,to);
        if(Math.abs(speed-1.0)>=0.001&&piece.length>0){
            piece=StudioTools.INSTANCE.timeStretch(piece,1.0/speed);
            if(c.getDurationSteps()>0){
                int block=(int)Math.round(c.getDurationSteps()*48000*60.0/project.getBpm()/4.0);
                if(piece.length>block) piece=java.util.Arrays.copyOf(piece,Math.max(0,block));
            }
        }
        int fadeIn=(int)Math.round(c.getFadeInSteps()*48000*60.0/project.getBpm()/4.0);
        int fadeOut=(int)Math.round(c.getFadeOutSteps()*48000*60.0/project.getBpm()/4.0);
        if(fadeIn>0||fadeOut>0)
            for(int i=0;i<piece.length;i++)
                piece[i]*=VocalClipEdit.INSTANCE.fadeGain(i,piece.length,fadeIn,fadeOut);
        return piece;
    }
    java.util.List<VocalEffectLayer> layersForClip(VocalClip c,VocalTrack owner){
        return c.getOwnEffect()?VocalStack.INSTANCE.effective(c)
            :VocalStack.INSTANCE.effective(owner);
    }
    void previewClip(VocalClip c){
        float[] whole=vocalAudio.get(c.getFileName()); if(whole==null){status("That vocal recording could not be found on this computer.");return;}
        float[] a=pieceAudio(c,whole);
        VocalTrack owner=trackForClip(c);
        float[] rendered=hearOriginal?stereoOf(a)
            :LiveVocalKt.bakeVocalStack(a,layersForClip(c,owner),project.getBpm(),48000);
        if(loopPreview){ session.queueVocalPreview(rendered,true); startAudio(); }
        else playFloat(rendered);
        status("Previewing "+c.getFileName()+(hearOriginal?" — original, no effect."
            :" with "+VocalStack.INSTANCE.describe(layersForClip(c,owner))+".")
            +(loopPreview?" Looping — ■ Stop Vocals stops it.":""));
    }
    void previewVocal(){
        VocalTrack t=track(); List<VocalClip> takes=TrackMix.INSTANCE.takesOn(project,t.getId());
        if(takes.isEmpty()){ status("Record your voice first, then you can hear it with the effect."); return; }
        previewClip(takes.get(takes.size()-1));
    }
    void saveVocalsThisWay(){ saveVocalsThisWay(track()); }
    /**
     * Apply / Bake the whole layer stack (v3.22): renders every
     * layer, in order, into a NEW vocal copy on its own new row
     * with one Clean layer. The original row, its layers and the
     * original recording are kept exactly as they were — nothing
     * is overwritten, even if the name matches. The baked copy is
     * selected, so she can add more layers on it and bake again,
     * as many times as she wants.
     */
    void saveVocalsThisWay(VocalTrack t){ List<VocalClip> takes=TrackMix.INSTANCE.takesOn(project,t.getId());
        if(takes.isEmpty()){status("Record a vocal first.");return;}
        VocalClip c=(selVocalClip!=null&&selVocalClip.getTrackId()==t.getId()
                &&project.getVocalClips().contains(selVocalClip))
            ? selVocalClip : takes.get(takes.size()-1);
        float[] whole=vocalAudio.get(c.getFileName());
        if(whole==null){status("That vocal recording could not be found.");return;}
        float[] a=pieceAudio(c,whole);
        java.util.List<VocalEffectLayer> layers=layersForClip(c,t);
        String n=ask("Name the baked vocal (new copy — original kept):",
            c.getFileName().replace(".wav","")+" — baked");
        if(n==null) return; pushUndo();
        float[] baked=LiveVocalKt.bakeVocalStack(a,layers,project.getBpm(),48000);
        // baked is stereo; store mono mix for the vocal library
        float[] mono=new float[baked.length/2];
        for(int i=0;i<mono.length;i++) mono[i]=(baked[i*2]+baked[i*2+1])/2f;
        String base=n.replaceAll("[^A-Za-z0-9 _-]","").trim();
        if(base.isEmpty()) base="Baked vocal";
        String file=base+".wav"; int suffix=2;
        while(vocalAudio.containsKey(file)) file=base+" "+(suffix++)+".wav";
        vocalAudio.put(file,mono); saveAudioFile("vocals",file,mono,1);
        // Its own new row, one Clean layer: the stack is IN the
        // copy now, so playing it must not run the stack again.
        int newRow=VocalGridRows.INSTANCE.addRow(project,base);
        VocalTrack bakedTrack=project.getVocalTracks().get(newRow);
        bakedTrack.getEffectLayers().clear();
        bakedTrack.getEffectLayers().add(VocalEffectLayer.fromPreset(VocalPreset.CLEAN));
        bakedTrack.setPreset(VocalPreset.CLEAN);
        bakedTrack.setParams(bakedTrack.getEffectLayers().get(0).getParams());
        // The copy sits at the same level/place as the piece did:
        // row volume/pan on the new row, piece volume/pan on it.
        bakedTrack.setVolume(t.getVolume()); bakedTrack.setPan(t.getPan());
        // Same timing nudge as the row it came from (the row
        // speed is already in the baked audio via pieceAudio,
        // so the new row plays at 100%).
        bakedTrack.setOffsetMs(t.getOffsetMs());
        VocalClip bakedClip=new VocalClip(file,c.getStartBar(),VocalPreset.CLEAN,c.getVolume(),
            bakedTrack.getParams().copy(),bakedTrack.getId(),false,false);
        bakedClip.setPan(c.getPan());
        bakedClip.getEffectLayers().add(VocalEffectLayer.fromPreset(VocalPreset.CLEAN));
        bakedClip.setParams(bakedClip.getEffectLayers().get(0).getParams());
        bakedClip.setStartStepOffset(c.getStartStepOffset());
        bakedClip.setDurationSteps(VocalGridRows.INSTANCE.durationStepsFor(mono.length,project.getBpm()));
        project.getVocalClips().add(bakedClip); selVocalClip=bakedClip;
        selTrack=newRow; vocalPanelRow=newRow; selVocalLayer=0;
        newSession(); changed();
        status("Baked "+layers.size()+" layer(s) into new copy \""+base+"\" on its own row at step "
            +((int)bakedClip.startStep(project.getStepsPerBar())+1)
            +". Original row and recording kept. Add more layers on the copy and bake again any time.");
    }
    void voiceSafety(){
        info("Voice safety — read before screaming\n\nWarm up first. Scream from your belly, not your throat.\n"
          +"Stop if it hurts, burns, or your voice goes hoarse — rest it.\nDrink water. Short takes are fine: the pitch-cluster\n"
          +"presets do the monster work so your throat does not have to.");
    }
    // ---------- Loops / Mixer / Project ----------
    JPanel loopsTab(){
        JPanel root=vbox(); root.add(head("Loops — editable, every note yours to change"));
        for(Pattern lp:Loops.INSTANCE.library()){
            int notes=lp.getChannels().stream().mapToInt(c->c.getNotes().size()).sum();
            root.add(flow(lab(lp.getName()+" — "+lp.getLengthSteps()+" steps, "+notes+" notes"),
                btn("▶ Preview Loop",e->{pushUndo(); withAudioLock(()->{ pattern(); project.getPatterns().set(selPattern,lp.copy(lp.getName())); });
                    playPattern(false); status("Previewing "+lp.getName()+" — Load it to keep it, Undo to go back.");}),
                btn("Load Into This Pattern",e->{pushUndo(); withAudioLock(()->project.getPatterns().set(selPattern,lp.copy(lp.getName()))); changed();
                    status(lp.getName()+" loaded. Edit any block, swap any sound."); tabs.setSelectedIndex(0);}),
                btn("Load As New Pattern",e->{pushUndo(); withAudioLock(()->{ project.getPatterns().add(lp.copy(lp.getName()));
                    project.getBlocks().add(new Block(project.getPatterns().size()-1,project.songLengthBars()));
                    selPattern=project.getPatterns().size()-1; session.setPatternIndex(selPattern); }); changed(); tabs.setSelectedIndex(0);})));
        }
        root.add(lab("Loops are starting points: change notes in Pattern/Piano Roll, swap sounds in Instruments, shape them in Shape Sound."));
        return root;
    }
    JPanel mixerTab(){
        JPanel root=vbox(); root.add(head("Mixer — every sound its own volume"));
        root.add(sliderRow("Master volume",0,1.5,project.getMasterVolume(),v->project.setMasterVolume((float)v)));
        root.add(flow(tog("Music mute",project.getMusicMute(),on->{project.setMusicMute(on); autosave();}),
            tog("Music solo",project.getMusicSolo(),on->{project.setMusicSolo(on); autosave();}),
            tog("Vocals mute",project.getVocalMute(),on->{project.setVocalMute(on); autosave();}),
            tog("Vocals solo",project.getVocalSolo(),on->{project.setVocalSolo(on); autosave();})));
        for(int i=0;i<pattern().getChannels().size();i++){ Channel c=pattern().getChannels().get(i); final int idx=i;
            root.add(flow(btn((i+1)+". "+c.displayName(),e->{selRow=idx; tabs.setSelectedIndex(TAB_EFFECTS);}),
                tog("Mute",c.getMute(),on->{c.setMute(on); autosave();}),
                tog("Solo",c.getSolo(),on->{c.setSolo(on); autosave();})));
            root.add(sliderRow(c.displayName()+" volume",0,1.5,c.getVolume(),v->c.setVolume((float)v)));
            root.add(sliderRow(c.displayName()+" pan",-1,1,c.getPan(),v->c.setPan((float)v)));
        }
        root.add(head("Vocal tracks"));
        VocalGridRows.INSTANCE.ensure(project);
        for(VocalTrack t:project.getVocalTracks()){
            root.add(flow(lab(t.getName()),tog("Mute",t.getMute(),on->{t.setMute(on); autosave();}),
                tog("Solo",t.getSolo(),on->{t.setSolo(on); autosave();})));
            root.add(sliderRow(t.getName()+" volume",0,1.5,t.getVolume(),v->t.setVolume((float)v)));
            root.add(sliderRow(t.getName()+" pan",-1,1,t.getPan(),v->t.setPan((float)v)));
        }
        root.add(head("Buses"));
        for(String bus:new String[]{"Drums","Bass","Music","Vocals","FX"})
            root.add(sliderRow(bus+" bus level",0,1.5,project.getBusLevels().getOrDefault(bus,1.0f),
                v->project.getBusLevels().put(bus,(float)v)));
        return root;
    }
    // ---------- DJ Decks (v3.30, free on PC/Linux) ----------
    // Two turntables: controls at the top, platters at the
    // bottom. Loading or playing a deck never changes the
    // song, the pattern or any file — the deck holds its own
    // copy of the sound. Record DJ Mix captures ONLY the
    // decks; Record Whole Mix is captured before the decks
    // are added, so neither recording leaks the other.
    JPanel djTab(){
        JPanel root=vbox();
        JPanel top=flow(bigBtn("✕ Exit DJ Decks",e->exitDjDecks()),
            head("DJ Decks — two turntables, your songs and sounds"));
        root.add(top);
        root.add(lab("<html><body style='width:900px'>Load this song whole, each grid track / stem, vocal track or pattern part on its own, "
            +"a saved song, a vocal, an export, a sample, a clip or a recent file onto each deck. "
            +"Play both, crossfade, cue, scratch the platters at the bottom, bend, tempo (vinyl: speed and pitch together), "
            +"pitch on its own, bass/mid/treble, filter and FX per deck, and sync the tempos. "
            +"A deck holds up to 8 minutes. BPM for a plain audio file is estimated from its beat and says so. "
            +"Your song and pattern are never changed by the decks.</body></html>"));
        djRecordBtn=btn(capturingDj?"■ Done — Save DJ Mix":"● Record DJ Mix (decks only, up to 5 minutes)",
                e->toggleRecordDjMix());
        root.add(flow(djRecordBtn,
            btn("■ Stop Both Decks",e->{ djMixer.stopBoth(); maybeStopDeckAudio(); refreshAll();
                status("Both decks stopped, back at their cue points. Your song is unchanged."); }),
            btn("▶ Play Both Decks",e->{
                boolean a=djMixer.getDeckA().play(), b=djMixer.getDeckB().play();
                if(a||b){ startDeckAudio(); refreshAll(); status("Both decks playing. Move the crossfader to blend them."); }
                else status("Both decks are empty. Load a track onto a deck first. Nothing changed."); })));
        root.add(djSliderRow("Crossfader (left = Deck A, right = Deck B)",-1,1,djMixer.getCrossfader(),
            v->djMixer.setCrossfader((float)v),"%.2f"));
        root.add(djSliderRow("DJ master volume",0,1.25,djMixer.getMasterVolume(),
            v->djMixer.setMasterVolume((float)v),"%.2f"));
        root.add(djSliderRow("Crossfader curve (left smooth, right sharp cut)",0,1,
            djMixer.getCrossfadeCurve(),v->djMixer.setCrossfadeCurve((float)v),"%.2f"));
        JPanel sampler=section("Sampler — 4 pads, capture from either deck, play over the mix");
        sampler.add(lab("<html><body style='width:900px'>Capture takes the deck's loop if one is set, otherwise the last 4 seconds it played. Pads play over both decks and are in the DJ mix recording.</body></html>"));
        for(int i=0;i<DjMixer.SAMPLER_PADS;i++){ final int pi=i;
            DjMixer.SamplerPad pad=djMixer.getSamplerPads().get(pi);
            sampler.add(flow(
                bigBtn("Pad "+(pi+1)+(pad.getLoaded()?" ▶ "+pad.getName():" (empty)"),
                    e->{ status(djMixer.triggerSampler(pi));
                        if(pad.getPlaying()) startDeckAudio(); refreshAll(); }),
                btn("Capture Deck A",e->{ status(djMixer.captureSampler(djMixer.getDeckA(),pi,4.0)); refreshAll(); }),
                btn("Capture Deck B",e->{ status(djMixer.captureSampler(djMixer.getDeckB(),pi,4.0)); refreshAll(); }),
                btn("Stop Pad",e->{ status(djMixer.stopSampler(pi)); maybeStopDeckAudio(); }),
                btn("Clear Pad",e->{ status(djMixer.clearSampler(pi)); refreshAll(); }),
                btn("Pad → Grid",e->{
                    DjMixer.SamplerPad pd=djMixer.getSamplerPads().get(pi);
                    if(!pd.getLoaded()||pd.getStereo()==null){ status("Pad "+(pi+1)+" is empty. Capture from a deck first. Nothing changed."); return; }
                    putStereoIntoGrid("Pad "+(pi+1)+" "+pd.getName(),pd.getStereo());
                })));
        }
        root.add(sampler);
        JPanel decks=new JPanel(new GridLayout(1,2,12,0)); decks.setBackground(bg);
        decks.add(djDeckPanel(djMixer.getDeckA(),djMixer.getDeckB(),0));
        decks.add(djDeckPanel(djMixer.getDeckB(),djMixer.getDeckA(),1));
        root.add(decks);
        root.add(head("Turntables — drag round a platter to scratch"));
        JPanel platters=new JPanel(new GridLayout(1,2,12,0)); platters.setBackground(bg);
        djPlatters[0]=new DjPlatterPanel(this,djMixer.getDeckA(),accent);
        djPlatters[1]=new DjPlatterPanel(this,djMixer.getDeckB(),new Color(140,90,255));
        platters.add(djPlatters[0]); platters.add(djPlatters[1]);
        root.add(platters);
        root.add(flow(lab("Deck A platter"),lab("Deck B platter — drag round to scratch, let go and Play takes over again.")));
        if(djTimer!=null) djTimer.stop();
        djTimer=new javax.swing.Timer(250,e->djTick());
        djTimer.start();
        return root;
    }
    void djTick(){
        if(tabs==null||tabs.getSelectedIndex()!=TAB_DJ){ if(djTimer!=null) djTimer.stop(); return; }
        DjDeck[] ds={djMixer.getDeckA(),djMixer.getDeckB()};
        for(int i=0;i<2;i++){
            if(djPosLabels[i]!=null) djPosLabels[i].setText(djPositionWords(ds[i]));
            if(djSeekSliders[i]!=null&&!djSeekSliders[i].getValueIsAdjusting())
                djSeekSliders[i].setValue((int)Math.round(ds[i].getProgress()*1000));
            if(djPlayBtns[i]!=null) djPlayBtns[i].setText(ds[i].getPlaying()?"⏸ Pause":"▶ Play");
            if(djPlatters[i]!=null) djPlatters[i].repaint();
            if(djWaveforms[i]!=null) djWaveforms[i].repaint();
        }
        if(djRecordBtn!=null&&capturingDj)
            djRecordBtn.setText("■ Done — Save DJ Mix ("+(djCapture==null?0:djCapture.getSeconds())+"s)");
        if(capturingDj&&djCapture!=null&&djCapture.isFull()){
            status("DJ mix recording reached the 5-minute cap — saving what it has.");
            finishRecordDjMix(); refreshAll(); return;
        }
        maybeStopDeckAudio();
    }
    String djPositionWords(DjDeck d){
        if(d.getTrack()==null) return d.getDeckName()+" is empty — load a track to play it.";
        return d.getTrack().describe()+"  •  "+djTime(d.getPositionSec())+" / "+djTime(d.getDurationSec())
            +(d.getPlaying()?"  •  playing":d.getScratching()?"  •  scratching":"  •  paused")
            +(d.getLoop()?"  •  loop on":"");
    }
    static String djTime(double sec){
        if(!Double.isFinite(sec)||sec<0) sec=0;
        int s=(int)Math.floor(sec); return (s/60)+":"+String.format("%02d",s%60);
    }
    JPanel djSliderRow(String label,double min,double max,double val,DoubleConsumer c,String fmt){
        JPanel p=new JPanel(new BorderLayout(6,0)); p.setBackground(bg); p.setMaximumSize(new Dimension(700,34));
        p.setAlignmentX(Component.LEFT_ALIGNMENT);
        JLabel l=lab(label); l.setPreferredSize(new Dimension(190,26)); p.add(l,BorderLayout.WEST);
        JSlider s=new JSlider(0,1000,(int)Math.round((val-min)/(max-min)*1000));
        s.setFocusable(false); s.setBackground(bg);
        JLabel v=lab(String.format(fmt,val)); v.setPreferredSize(new Dimension(64,26));
        // Deck knobs are live only: they never touch the song,
        // so no autosave here (unlike song slider rows).
        s.addChangeListener(e->{ double x=min+(max-min)*s.getValue()/1000.0;
            v.setText(String.format(fmt,x)); c.accept(x); });
        p.add(s,BorderLayout.CENTER); p.add(v,BorderLayout.EAST); return p;
    }
    JPanel djDeckPanel(DjDeck deck,DjDeck other,int idx){
        JPanel box=section(deck.getDeckName());
        djPosLabels[idx]=lab(djPositionWords(deck));
        box.add(djPosLabels[idx]);
        djWaveforms[idx]=new DjWaveformPanel(this,deck,idx==0?accent:new Color(140,90,255));
        box.add(djWaveforms[idx]);
        box.add(lab("Waveform — click/drag to seek. Marks: cue, hot cues, loop."));
        box.add(flow(
            btn("Load "+deck.getDeckName()+" (browse)…",e->djLoadDialog(deck)),
            btn("Load This Song",e->djLoadItem(deck,new DjLibraryItem(
                project.getName(),DjSourceKind.CURRENT_SONG,"","current:",project.getBpm(),0L))),
            btn("Eject",e->{ deck.eject(); maybeStopDeckAudio(); refreshAll();
                status(deck.getDeckName()+" ejected. Your song is unchanged."); })));
        box.add(flow(
            btn("Save Track As…",e->saveDeckTrackAs(deck)),
            btn("Track → Grid (sample row)",e->{
                if(deck.getTrack()==null){ status(deck.getDeckName()+" is empty. Load a track first. Nothing changed."); return; }
                putStereoIntoGrid(deck.getTrack().getName(),deck.getTrack().getStereo());
            })));
        JButton play=bigBtn(deck.getPlaying()?"⏸ Pause":"▶ Play",e->{
            if(deck.getTrack()==null){ status(deck.getDeckName()+" is empty. Load a track first, then press Play. Nothing changed."); return; }
            deck.togglePlay(); if(deck.getPlaying()) startDeckAudio(); maybeStopDeckAudio(); refreshAll();
            status(deck.getDeckName()+(deck.getPlaying()?" playing: "+deck.getTrack().describe():" paused at "+djTime(deck.getPositionSec())+".")); });
        djPlayBtns[idx]=play;
        box.add(flow(play,
            btn("Cue",e->{ if(deck.cueButton()){ if(deck.getPlaying()) startDeckAudio(); refreshAll();
                    status(deck.getDeckName()+(deck.getPlaying()?" playing from the cue point.":" back at the cue point, paused.")); }
                else status(deck.getDeckName()+" is empty. Load a track first. Nothing changed."); }),
            btn("Set Cue Here",e->{ if(deck.getTrack()==null){ status(deck.getDeckName()+" is empty. Load a track first. Nothing changed."); return; }
                deck.setCueHere(); status(deck.getDeckName()+" cue set at "+djTime(deck.getCueFrames()/48000.0)+"."); }),
            btn("■ Stop",e->{ deck.stop(); maybeStopDeckAudio(); refreshAll();
                status(deck.getDeckName()+" stopped, back at its cue point."); }),
            btn("Sync To "+other.getDeckName(),e->status(deck.syncTo(other)))));
        box.add(flow(
            btn("−5s",e->{ deck.nudgeSeconds(-5); status(deck.getDeckName()+" back 5 seconds, now "+djTime(deck.getPositionSec())+"."); }),
            btn("+5s",e->{ deck.nudgeSeconds(5); status(deck.getDeckName()+" forward 5 seconds, now "+djTime(deck.getPositionSec())+"."); }),
            tog("Loop",deck.getLoop(),on->{ deck.setLoop(on);
                status(deck.getDeckName()+(on?" will loop from its cue point to the end.":" loop off.")); }),
            djBendButton("Bend − hold",deck,0.92),
            djBendButton("Bend + hold",deck,1.08)));
        JPanel hot=flow(lab("Hot cues:"));
        for(int i=0;i<DjDeck.HOT_CUES;i++){ final int hi=i;
            Double at=deck.hotCue(hi);
            JButton hb=btn((hi+1)+(at==null?"":" @"+djTime(at/48000.0)),e->{
                status(deck.hotCueButton(hi));
                if(deck.getPlaying()) startDeckAudio(); refreshAll(); });
            hb.addMouseListener(new MouseAdapter(){
                public void mousePressed(MouseEvent e){
                    if(SwingUtilities.isRightMouseButton(e)){ status(deck.clearHotCue(hi)); refreshAll(); } } });
            hot.add(hb);
        }
        hot.add(btn("Clear Hot Cues",e->{ deck.clearHotCues(); refreshAll();
            status(deck.getDeckName()+" hot cues cleared."); }));
        box.add(hot);
        box.add(flow(
            btn("Loop In",e->status(deck.setLoopInHere())),
            btn("Loop Out",e->{ status(deck.setLoopOutHere()); refreshAll(); }),
            btn("Clear Loop",e->{ status(deck.clearLoopPoints()); refreshAll(); }),
            lab("Beat loop:"),
            btn("1",e->{ status(deck.setBeatLoop(1)); refreshAll(); }),
            btn("2",e->{ status(deck.setBeatLoop(2)); refreshAll(); }),
            btn("4",e->{ status(deck.setBeatLoop(4)); refreshAll(); }),
            btn("8",e->{ status(deck.setBeatLoop(8)); refreshAll(); })));
        box.add(flow(lab("Beat jump:"),
            btn("−8",e->status(deck.jumpBeats(-8))),
            btn("−4",e->status(deck.jumpBeats(-4))),
            btn("−1",e->status(deck.jumpBeats(-1))),
            btn("+1",e->status(deck.jumpBeats(1))),
            btn("+4",e->status(deck.jumpBeats(4))),
            btn("+8",e->status(deck.jumpBeats(8)))));
        box.add(flow(
            tog("Preview cue (hear past crossfader)",deck.getPreview(),
                on->{ deck.setPreview(on);
                    status(deck.getDeckName()+(on?" preview ON — you hear it whatever the crossfader does (same speakers).":" preview off.")); })));
        // Seek slider (its own row so the timer can move it).
        JPanel seek=new JPanel(new BorderLayout(6,0)); seek.setBackground(bg);
        seek.setMaximumSize(new Dimension(700,34)); seek.setAlignmentX(Component.LEFT_ALIGNMENT);
        JLabel sl=lab("Seek"); sl.setPreferredSize(new Dimension(190,26)); seek.add(sl,BorderLayout.WEST);
        JSlider ss=new JSlider(0,1000,(int)Math.round(deck.getProgress()*1000));
        ss.setFocusable(false); ss.setBackground(bg);
        ss.addChangeListener(e->{ if(ss.getValueIsAdjusting()) deck.seekFraction(ss.getValue()/1000.0); });
        djSeekSliders[idx]=ss; seek.add(ss,BorderLayout.CENTER);
        box.add(seek);
        box.add(djSliderRow(deck.getDeckName()+" volume",0,1.25,deck.getVolume(),
            v->deck.setVolume((float)v),"%.2f"));
        box.add(djSliderRow("Gain / trim (dB)",-24,12,deck.getTrimDb(),
            v->deck.setTrimDb((float)v),"%+.0f"));
        box.add(djSliderRow("Tempo % (vinyl: speed+pitch)",-50,50,deck.getTempoPercent(),
            v->deck.setTempoPercent(v),"%+.1f"));
        box.add(djSliderRow("Pitch (semitones, tempo stays)",-12,12,deck.getPitchSemitones(),
            v->deck.setPitchSemitones(v),"%+.1f"));
        box.add(djSliderRow("Bass (dB)",-24,12,deck.getEqLowDb(),v->deck.setEqLowDb((float)v),"%+.0f"));
        box.add(djSliderRow("Mid (dB)",-24,12,deck.getEqMidDb(),v->deck.setEqMidDb((float)v),"%+.0f"));
        box.add(djSliderRow("Treble (dB)",-24,12,deck.getEqHighDb(),v->deck.setEqHighDb((float)v),"%+.0f"));
        box.add(djSliderRow("Filter (left lowpass, right highpass)",-1,1,deck.getFilter(),
            v->deck.setFilter((float)v),"%.2f"));
        box.add(djSliderRow("FX Echo",0,1,deck.getFxEcho(),v->deck.setFxEcho((float)v),"%.2f"));
        box.add(djSliderRow("FX Flanger",0,1,deck.getFxFlanger(),v->deck.setFxFlanger((float)v),"%.2f"));
        box.add(djSliderRow("FX Crush",0,1,deck.getFxCrush(),v->deck.setFxCrush((float)v),"%.2f"));
        box.setPreferredSize(new Dimension(730,box.getPreferredSize().height));
        box.setAlignmentX(Component.LEFT_ALIGNMENT);
        return box;
    }
    JButton djBendButton(String text,DjDeck deck,double factor){
        JButton b=btn(text,e->{});
        b.addMouseListener(new MouseAdapter(){
            public void mousePressed(MouseEvent e){ deck.setBendFactor(factor); }
            public void mouseReleased(MouseEvent e){ deck.setBendFactor(1.0); }
            public void mouseExited(MouseEvent e){ deck.setBendFactor(1.0); } });
        return b;
    }
    void exitDjDecks(){
        if(capturingDj) finishRecordDjMix();
        djMixer.stopBoth();
        if(djTimer!=null) djTimer.stop();
        maybeStopDeckAudio();
        tabs.setSelectedIndex(TAB_PATTERN);
        status("Exited DJ Decks — both decks stopped. Your song is exactly as you left it.");
    }
    /** End the audio thread when it was only running for decks. */
    void maybeStopDeckAudio(){
        if(decksOnlyAudio&&!djMixer.getAnyPlaying()&&!capturingDj){
            decksOnlyAudio=false;
            // Hear Myself Live keeps its lane; decks stopping
            // never silences her voice.
            if(hearMyself) monitorOnlyAudio=true; else playing=false;
        }
    }
    // ----- DJ library: everything she made, without touching it -----
    java.util.List<DjLibraryItem> djLibraryItems(){
        java.util.List<DjLibraryItem> items=new ArrayList<>();
        Set<String> seen=new HashSet<>();
        java.util.function.Consumer<DjLibraryItem> add=it->{
            if(seen.add(it.getKind()+"|"+it.getLocator())) items.add(it); };
        add.accept(new DjLibraryItem(project.getName(),DjSourceKind.CURRENT_SONG,
            "the song open now","current:",project.getBpm(),Long.MAX_VALUE));
        // Individual tracks/stems/parts of this song, by name:
        // each grid row, each vocal row, each pattern part.
        // Loading one never changes the project.
        if(!project.getPatterns().isEmpty()){
            java.util.List<Channel> rows=project.getPatterns().get(0).getChannels();
            for(int i=0;i<rows.size();i++)
                add.accept(new DjLibraryItem(rows.get(i).displayName(),
                    DjSourceKind.GRID_TRACK,"grid row "+(i+1)+" on its own",
                    "gridtrack:"+i,project.getBpm(),0L));
        }
        for(VocalTrack vt:project.getVocalTracks())
            add.accept(new DjLibraryItem(vt.getName(),
                DjSourceKind.VOCAL_TRACK,"vocal row on its own",
                "vocaltrack:"+vt.getId(),project.getBpm(),0L));
        for(int i=0;i<project.getPatterns().size();i++)
            add.accept(new DjLibraryItem(project.getPatterns().get(i).getName(),
                DjSourceKind.PATTERN_PART,"pattern "+(i+1)+" looped",
                "patternpart:"+i,project.getBpm(),0L));
        // Saved songs: default + chosen + recent folders, recent files.
        for(Path dir:djDirs(FolderKind.SONG,"songs")) djScanDir(dir,".json",DjSourceKind.SAVED_SONG,"song:",add);
        for(Path dir:djDirs(FolderKind.PROJECT,"projects")) djScanDir(dir,".json",DjSourceKind.SAVED_SONG,"song:",add);
        for(String name:new TreeMap<>(vocalAudio).keySet())
            add.accept(new DjLibraryItem(name.replace(".wav",""),DjSourceKind.VOCAL,"","vocal:"+name,null,0L));
        for(Path dir:djDirs(FolderKind.VOCALS,"vocals")) djScanDir(dir,null,DjSourceKind.VOCAL,"file:",add);
        for(Path dir:djDirs(FolderKind.EXPORTS,"exports")) djScanDir(dir,null,DjSourceKind.EXPORT,"file:",add);
        for(String name:new TreeMap<>(sampleAudio).keySet())
            add.accept(new DjLibraryItem(name.replace(".wav",""),DjSourceKind.SAMPLE,"","sample:"+name,null,0L));
        djScanDir(homeDir().resolve("samples"),null,DjSourceKind.SAMPLE,"file:",add);
        for(String name:new TreeMap<>(clipAudio).keySet())
            add.accept(new DjLibraryItem(name.replace(".wav",""),DjSourceKind.CLIP,"","clip:"+name,null,0L));
        djScanDir(homeDir().resolve("clips"),null,DjSourceKind.CLIP,"file:",add);
        for(FolderKind kind:FolderKind.values())
            for(String path:folderPrefs.getRecentFiles().getOrDefault(kind,List.of())){
                File f=new File(path); if(!f.isFile()) continue;
                String parent=f.getParentFile()==null?"":f.getParentFile().getName();
                DjSourceKind k=DjLibrary.INSTANCE.kindForFolder(parent,f.getName());
                if(k==DjSourceKind.SAVED_SONG)
                    add.accept(new DjLibraryItem(f.getName().replace(".json",""),k,"recent","song:"+path,null,f.lastModified()));
                else if(DjLibrary.INSTANCE.isDeckAudio(f.getName()))
                    add.accept(new DjLibraryItem(f.getName(),DjSourceKind.RECENT,"recent","file:"+path,null,f.lastModified()));
            }
        return DjLibrary.INSTANCE.ordered(items);
    }
    java.util.List<Path> djDirs(FolderKind kind,String sub){
        java.util.List<Path> dirs=new ArrayList<>();
        dirs.add(homeDir().resolve(sub));
        String chosen=folderPrefs.chosenFolder(kind);
        if(chosen!=null) dirs.add(Paths.get(chosen));
        for(String r:folderPrefs.getRecentFolders().getOrDefault(kind,List.of())) dirs.add(Paths.get(r));
        return dirs;
    }
    void djScanDir(Path dir,String ext,DjSourceKind kind,String prefix,
            java.util.function.Consumer<DjLibraryItem> add){
        if(dir==null||!Files.isDirectory(dir)) return;
        try(var stream=Files.list(dir)){
            stream.filter(Files::isRegularFile).forEach(f->{
                String n=f.getFileName().toString();
                boolean ok=ext!=null?n.toLowerCase().endsWith(ext)
                    :DjLibrary.INSTANCE.isDeckAudio(n);
                if(!ok) return;
                long mod=0; try{ mod=Files.getLastModifiedTime(f).toMillis(); }catch(Exception ignored){}
                add.accept(new DjLibraryItem(
                    ext!=null?n.substring(0,n.length()-ext.length()):n,
                    kind,"",prefix+f.toAbsolutePath(),null,mod));
            });
        }catch(Exception ignored){}
    }
    void djLoadDialog(DjDeck deck){
        java.util.List<DjLibraryItem> items=djLibraryItems();
        JDialog dialog=new JDialog(frame,"Load "+deck.getDeckName(),false);
        JPanel root=vbox();
        root.add(head("Load "+deck.getDeckName()+" — your song is not changed"));
        root.add(lab("This song whole, each grid track / stem and vocal track on its own, pattern parts, "
            +"saved songs, vocals, exports, samples, clips and recent files. "
            +"Up to 8 minutes per deck. Double-click to load onto "+deck.getDeckName()
            +" — loading replaces what is on that deck only; your project is not changed."));
        java.util.List<DjLibraryItem> shown=new ArrayList<>(items);
        DefaultListModel<String> model=new DefaultListModel<>();
        for(DjLibraryItem it:shown) model.addElement(it.getPickerLabel());
        JTextField search=new JTextField();
        search.setFont(new Font("SansSerif",Font.PLAIN,15));
        root.add(flow(lab("Browse / search:"),search));
        search.getDocument().addDocumentListener(new javax.swing.event.DocumentListener(){
            void fill(){ String q=search.getText().trim().toLowerCase();
                shown.clear(); model.clear();
                for(DjLibraryItem it:items)
                    if(q.isEmpty()||it.getPickerLabel().toLowerCase().contains(q)){
                        shown.add(it); model.addElement(it.getPickerLabel()); } }
            public void insertUpdate(javax.swing.event.DocumentEvent e){fill();}
            public void removeUpdate(javax.swing.event.DocumentEvent e){fill();}
            public void changedUpdate(javax.swing.event.DocumentEvent e){fill();}
        });
        JList<String> list=new JList<>(model);
        list.setFont(new Font("SansSerif",Font.PLAIN,15));
        list.setSelectionMode(ListSelectionModel.SINGLE_SELECTION);
        if(!items.isEmpty()) list.setSelectedIndex(0);
        JScrollPane sp=new JScrollPane(list); sp.setPreferredSize(new Dimension(760,420));
        root.add(sp);
        Runnable loadSel=()->{
            int i=list.getSelectedIndex();
            if(i<0||i>=shown.size()){ status("Pick something from the list first, then Load. Nothing changed."); return; }
            dialog.dispose(); djLoadItem(deck,shown.get(i));
        };
        list.addMouseListener(new MouseAdapter(){
            public void mouseClicked(MouseEvent e){ if(e.getClickCount()==2) loadSel.run(); } });
        root.add(flow(bigBtn("Load Onto "+deck.getDeckName(),e->loadSel.run()),
            btn("Load A File From Anywhere…",e->{
                JFileChooser fc=new JFileChooser(homeDir().toFile());
                fc.setDialogTitle("Load audio or a saved song onto "+deck.getDeckName());
                if(fc.showOpenDialog(dialog)!=JFileChooser.APPROVE_OPTION) return;
                File f=fc.getSelectedFile(); if(f==null) return;
                rememberFile(FolderKind.PROJECT,f);
                String parent=f.getParentFile()==null?"":f.getParentFile().getName();
                DjSourceKind k=DjLibrary.INSTANCE.kindForFolder(parent,f.getName());
                dialog.dispose();
                if(f.getName().toLowerCase().endsWith(".json"))
                    djLoadItem(deck,new DjLibraryItem(f.getName(),DjSourceKind.SAVED_SONG,"","song:"+f.getAbsolutePath(),null,f.lastModified()));
                else
                    djLoadItem(deck,new DjLibraryItem(f.getName(),k,"","file:"+f.getAbsolutePath(),null,f.lastModified()));
            }),
            btn("Cancel",e->dialog.dispose())));
        dialog.setContentPane(scroll(root));
        dialog.setSize(820,640); dialog.setLocationRelativeTo(frame); dialog.setVisible(true);
    }
    /** Decode/render off the UI thread, then put it on the deck.
     *  Any failure is plain words and nothing changes. */
    void djLoadItem(DjDeck deck,DjLibraryItem item){
        status("Loading "+item.getName()+" onto "+deck.getDeckName()+"…");
        new Thread(()->{
            try{
                DjTrack track=djDecodeItem(item);
                SwingUtilities.invokeLater(()->{
                    deck.load(track); refreshAll();
                    status(deck.getDeckName()+" loaded: "+track.describe()
                        +". Press Play. Your song is unchanged.");
                });
            }catch(Throwable ex){
                String msg=ex.getMessage();
                if(msg==null||msg.isBlank()) msg="That could not be loaded onto a deck. Nothing changed.";
                final String plain=msg;
                SwingUtilities.invokeLater(()->status(plain));
            }
        },"dj-load").start();
    }
    DjTrack djDecodeItem(DjLibraryItem item) throws Exception {
        String loc=item.getLocator();
        if(loc.equals("current:")){
            // Snapshot under the audio lock so a live edit cannot
            // tear the render; the deck gets its own copy.
            Project snap; Map<String,float[]> v,c,s;
            synchronized(audioLock){
                snap=ProjectIO.INSTANCE.load(ProjectIO.INSTANCE.save(project));
                v=new LinkedHashMap<>(vocalAudio); c=new LinkedHashMap<>(clipAudio);
                s=new LinkedHashMap<>(sampleAudio);
            }
            return DjTracks.INSTANCE.fromSong(snap,v,c,s,Map.of(),DjSourceKind.CURRENT_SONG);
        }
        if(loc.startsWith("gridtrack:")||loc.startsWith("vocaltrack:")
                ||loc.startsWith("patternpart:")){
            Project snap; Map<String,float[]> v,c,s;
            synchronized(audioLock){
                snap=ProjectIO.INSTANCE.load(ProjectIO.INSTANCE.save(project));
                v=new LinkedHashMap<>(vocalAudio); c=new LinkedHashMap<>(clipAudio);
                s=new LinkedHashMap<>(sampleAudio);
            }
            int n;
            try{ n=Integer.parseInt(loc.substring(loc.indexOf(':')+1)); }
            catch(Exception e){ throw new IllegalArgumentException(
                "That track is not there any more. Nothing changed."); }
            if(loc.startsWith("gridtrack:"))
                return DjTracks.INSTANCE.fromGridTrack(snap,n,v,c,s);
            if(loc.startsWith("vocaltrack:"))
                return DjTracks.INSTANCE.fromVocalTrack(snap,n,v,c,s);
            return DjTracks.INSTANCE.fromPatternPart(snap,n,v,c,s,4);
        }
        if(loc.startsWith("song:")){
            Path f=Paths.get(loc.substring(5));
            Project p;
            try{ p=ProjectIO.INSTANCE.load(Files.readString(f)); }
            catch(Exception e){ throw new IllegalArgumentException(
                "\""+item.getName()+"\" could not be read as a saved song — it may be damaged. Nothing changed."); }
            return DjTracks.INSTANCE.fromSong(p,vocalAudio,clipAudio,sampleAudio,
                Map.of(),DjSourceKind.SAVED_SONG);
        }
        if(loc.startsWith("vocal:")){
            float[] mono=vocalAudio.get(loc.substring(6));
            if(mono==null) throw new IllegalArgumentException(
                "\""+item.getName()+"\" is not loaded any more. Nothing changed.");
            return DjTracks.INSTANCE.fromVocal(item.getName(),mono,DjSourceKind.VOCAL);
        }
        if(loc.startsWith("sample:")||loc.startsWith("clip:")){
            boolean isSample=loc.startsWith("sample:");
            float[] stereo=(isSample?sampleAudio:clipAudio).get(loc.substring(isSample?7:5));
            if(stereo==null) throw new IllegalArgumentException(
                "\""+item.getName()+"\" is not loaded any more. Nothing changed.");
            return DjTracks.INSTANCE.fromStereo(item.getName(),stereo,
                isSample?DjSourceKind.SAMPLE:DjSourceKind.CLIP,true);
        }
        if(loc.startsWith("file:")){
            Path f=Paths.get(loc.substring(5));
            byte[] bytes;
            try{ bytes=Files.readAllBytes(f); }
            catch(Exception e){ throw new IllegalArgumentException(
                "\""+item.getName()+"\" could not be read — it may have moved or been deleted. Nothing changed."); }
            float[] stereo;
            try{ stereo=decodeAudioStereo(bytes,f.getFileName().toString()); }
            catch(Exception e){ throw new IllegalArgumentException(
                "\""+item.getName()+"\" could not be read as audio — it may be damaged, or a format this app cannot open. WAV works best. Nothing changed."); }
            return DjTracks.INSTANCE.fromStereo(item.getName(),stereo,item.getKind(),true);
        }
        throw new IllegalArgumentException("That cannot go on a deck. Nothing changed.");
    }
    // ----- Record DJ Mix: decks only, saved as a file -----
    void toggleRecordDjMix(){
        if(capturingDj){ finishRecordDjMix(); refreshAll(); return; }
        if(djMixer.getDeckA().getTrack()==null&&djMixer.getDeckB().getTrack()==null){
            status("Load a track onto a deck first, then record the DJ mix. Nothing changed.");
            return;
        }
        djCapture=new MixCapture(); djCapture.start(); capturingDj=true;
        startDeckAudio(); refreshAll();
        status("● Recording the DJ mix — decks only, your song is not in it and is not changed. "
            +"Play the decks and move the crossfader, then ■ Done — Save DJ Mix (up to 5 minutes).");
    }
    /** Save a deck's track as a WAV where the user chooses. */
    void saveDeckTrackAs(DjDeck deck){
        if(deck.getTrack()==null){
            status(deck.getDeckName()+" is empty. Load a track first. Nothing changed.");
            return;
        }
        String suggested=FolderPrefs.Companion.safeFileName(
            deck.getTrack().getName(),"wav");
        File f=pick(true,FolderKind.EXPORTS,suggested,
            "Save "+deck.getDeckName()+" track where you choose");
        if(f==null){ status("Save cancelled. Nothing changed."); return; }
        try{
            writeWav(f.toPath(),deck.getTrack().getStereo(),2);
            status(deck.getDeckName()+" track saved: "+f.getAbsolutePath()
                +" (full stereo). Your song is unchanged.");
        }catch(Exception e){
            status("Could not save there: "+e.getMessage()+" Nothing changed.");
        }
    }
    /**
     * Put stereo audio into the grid as a whole-song sample
     * track row (like a vocal row). Explicit button only:
     * pushUndo first, pattern blocks untouched, Undo removes
     * the row. Stereo copy kept in Clips, mono row audio in
     * Vocals (grid rows play mono like vocal rows).
     */
    void putStereoIntoGrid(String displayName,float[] stereo){
        if(stereo==null||stereo.length<2){
            status("There is no sound to put into the grid. Nothing changed.");
            return;
        }
        String base=displayName.replaceAll("[^A-Za-z0-9 _-]","").trim();
        if(base.isBlank()) base="Deck track";
        String file=base+".wav";
        int n=2;
        while(vocalAudio.containsKey(file)) file=base+" "+(n++)+".wav";
        float[] mono=new float[stereo.length/2];
        for(int i=0;i<mono.length;i++) mono[i]=(stereo[i*2]+stereo[i*2+1])/2f;
        vocalAudio.put(file,mono); saveAudioFile("vocals",file,mono,1);
        clipAudio.put(file,stereo); saveAudioFile("clips",file,stereo,2);
        pushUndo();
        DjGridSample.Result r;
        synchronized(audioLock){
            r=DjGridSample.INSTANCE.putIntoGrid(project,file,displayName,mono.length);
            newSession();
        }
        selTrack=project.getVocalTracks().indexOf(r.getTrack());
        vocalRowSelected=true; selVocalClip=r.getClip();
        changed(); tabs.setSelectedIndex(TAB_PATTERN);
        status(r.getMessage()+" Grid rows play mono like vocal rows; "
            +"the stereo copy is saved in Clips as "+file+".");
    }
    void finishRecordDjMix(){
        if(!capturingDj||djCapture==null) return;
        capturingDj=false;
        boolean hitCap=djCapture.isFull();
        float[] stereo=djCapture.stopToStereoFloat();
        maybeStopDeckAudio();
        if(stereo.length<9600){
            status("Nothing was recorded — play the decks while recording, then Done. Nothing changed.");
            return;
        }
        // Save where the user chooses (picker opens in the
        // Exports folder), plus copies in Vocals/Clips so it
        // can go back on a deck or into the grid. The project
        // itself is not touched unless she says put it in.
        File chosen=pick(true,FolderKind.EXPORTS,
            FolderPrefs.Companion.safeFileName("DJ mix","wav"),
            "Save DJ mix ("+(stereo.length/96000)+" seconds"
            +(hitCap?", 5-minute cap reached":"")+") where you choose");
        String file="DJ mix.wav";
        String savedWords;
        if(chosen!=null){
            file=chosen.getName();
            try{ writeWav(chosen.toPath(),stereo,2);
                savedWords="DJ mix saved: "+chosen.getAbsolutePath()+" (full stereo).";
            }catch(Exception e){
                savedWords="Could not save there ("+e.getMessage()
                    +"), but a copy is kept in Vocals.";
            }
        } else {
            savedWords="Save cancelled — a copy of the DJ mix is kept in Vocals as DJ mix.wav.";
        }
        float[] mono=new float[stereo.length/2];
        for(int i=0;i<mono.length;i++) mono[i]=(stereo[i*2]+stereo[i*2+1])/2f;
        vocalAudio.put(file,mono); saveAudioFile("vocals",file,mono,1);
        clipAudio.put(file,stereo); saveAudioFile("clips",file,stereo,2);
        status(savedWords+" Your song is unchanged.");
        if(confirm("Put this DJ mix into the grid as a whole-song sample track row?\n"
                +"It will play with the song like a vocal row — move, trim, volume and effects on its row. "
                +"Your pattern does not change, and Undo removes it.")){
            putStereoIntoGrid(file.replace(".wav",""),stereo);
        }
    }
    /** Waveform strip: peaks, position, cue/hot/loop marks,
     *  click or drag to seek. */
    static class DjWaveformPanel extends JPanel {
        final Main main; final DjDeck deck; final Color accent;
        DjTrack cachedTrack=null; float[] peaks=null;
        DjWaveformPanel(Main main,DjDeck deck,Color accent){
            this.main=main; this.deck=deck; this.accent=accent;
            setBackground(new Color(10,10,18));
            setPreferredSize(new Dimension(560,90));
            setMaximumSize(new Dimension(1200,90));
            setToolTipText("Waveform. Click or drag to seek.");
            MouseAdapter seek=new MouseAdapter(){
                void go(MouseEvent e){
                    if(deck.getTrack()==null){
                        main.status(deck.getDeckName()+" is empty — load a track first. Nothing changed.");
                        return;
                    }
                    deck.seekFraction((double)e.getX()/Math.max(1,getWidth()));
                    repaint();
                }
                public void mousePressed(MouseEvent e){ go(e); }
                public void mouseDragged(MouseEvent e){ go(e); }
            };
            addMouseListener(seek); addMouseMotionListener(seek);
        }
        protected void paintComponent(Graphics g0){
            super.paintComponent(g0);
            Graphics2D g=(Graphics2D)g0;
            int w=getWidth(), h=getHeight(), mid=h/2;
            DjTrack track=deck.getTrack();
            if(track==null){
                g.setColor(main.fg); g.setFont(new Font("SansSerif",Font.PLAIN,14));
                g.drawString(deck.getDeckName()+" empty — Load a track and its waveform shows here.",10,mid+5);
                return;
            }
            if(track!=cachedTrack){ cachedTrack=track; peaks=track.peaks(240); }
            // Loop region shading.
            if(deck.getLoopOutFrames()>deck.getLoopInFrames()&&track.getFrames()>0){
                int x1=(int)(deck.getLoopInFrames()/track.getFrames()*w);
                int x2=(int)(deck.getLoopOutFrames()/track.getFrames()*w);
                g.setColor(new Color(60,200,120,70));
                g.fillRect(x1,0,Math.max(2,x2-x1),h);
            }
            g.setColor(accent);
            int n=peaks.length;
            for(int i=0;i<n;i++){
                int x=i*w/n;
                int bh=Math.max(1,(int)(peaks[i]*(h/2-4)));
                g.drawLine(x,mid-bh,x,mid+bh);
            }
            // Cue + hot cue marks.
            if(track.getFrames()>0){
                g.setColor(Color.YELLOW);
                int cx=(int)(deck.getCueFrames()/track.getFrames()*w);
                g.drawLine(cx,0,cx,h);
                g.setColor(new Color(120,220,255));
                for(int i=0;i<DjDeck.HOT_CUES;i++){
                    Double at=deck.hotCue(i);
                    if(at!=null){ int x=(int)(at/track.getFrames()*w);
                        g.drawLine(x,0,x,14); }
                }
            }
            // Playhead.
            g.setColor(Color.WHITE);
            int px=(int)(deck.getProgress()*w);
            g.setStroke(new BasicStroke(2));
            g.drawLine(px,0,px,h);
        }
    }
    /** One turntable platter: drag round it to scratch. */
    static class DjPlatterPanel extends JPanel {
        final Main main; final DjDeck deck; final Color accent;
        Double lastAngle=null; long lastTimeMs=0; double smoothed=0;
        DjPlatterPanel(Main main,DjDeck deck,Color accent){
            this.main=main; this.deck=deck; this.accent=accent;
            setBackground(main.bg); setPreferredSize(new Dimension(360,360));
            setToolTipText("Turntable platter. Drag round to scratch.");
            addMouseListener(new MouseAdapter(){
                public void mousePressed(MouseEvent e){
                    double dx=e.getX()-getWidth()/2.0, dy=e.getY()-getHeight()/2.0;
                    if(dx*dx+dy*dy<36*36) return; // centre label
                    if(deck.getTrack()==null){
                        main.status(deck.getDeckName()+" is empty — load a track first, then scratch. Nothing changed.");
                        return;
                    }
                    lastAngle=Math.atan2(dy,dx); lastTimeMs=System.currentTimeMillis();
                    smoothed=0; deck.setScratchVelocity(0.0); main.startDeckAudio(); repaint();
                }
                public void mouseReleased(MouseEvent e){
                    if(lastAngle!=null){ lastAngle=null; deck.setScratchVelocity(null);
                        main.maybeStopDeckAudio(); repaint(); }
                }
            });
            addMouseMotionListener(new MouseMotionAdapter(){
                public void mouseDragged(MouseEvent e){
                    if(lastAngle==null) return;
                    double dx=e.getX()-getWidth()/2.0, dy=e.getY()-getHeight()/2.0;
                    double angle=Math.atan2(dy,dx);
                    double delta=angle-lastAngle;
                    while(delta>Math.PI) delta-=2*Math.PI;
                    while(delta<-Math.PI) delta+=2*Math.PI;
                    long now=System.currentTimeMillis();
                    long dt=Math.max(1,Math.min(200,now-lastTimeMs));
                    // One platter turn = 1.8 s of audio at 33 rpm.
                    double movedFrames=delta/(2*Math.PI)*1.8*48000.0;
                    double velocity=movedFrames/(dt/1000.0*48000.0);
                    smoothed=smoothed*0.55+velocity*0.45;
                    lastAngle=angle; lastTimeMs=now;
                    deck.setScratchVelocity(Math.max(-8,Math.min(8,smoothed)));
                    repaint();
                }
            });
        }
        protected void paintComponent(Graphics g0){
            super.paintComponent(g0);
            Graphics2D g=(Graphics2D)g0;
            g.setRenderingHint(RenderingHints.KEY_ANTIALIASING,RenderingHints.VALUE_ANTIALIAS_ON);
            int cx=getWidth()/2, cy=getHeight()/2;
            int r=Math.min(getWidth(),getHeight())/2-8;
            if(r<=20) return;
            g.setColor(main.panel); g.fillOval(cx-r,cy-r,r*2,r*2);
            int vr=(int)(r*0.94);
            g.setColor(new Color(10,10,18)); g.fillOval(cx-vr,cy-vr,vr*2,vr*2);
            g.setColor(new Color(255,255,255,60));
            for(int i=1;i<=7;i++){ int gr=(int)(r*(0.42+i*0.07));
                g.drawOval(cx-gr,cy-gr,gr*2,gr*2); }
            // Progress ring.
            g.setStroke(new BasicStroke(Math.max(3,r*0.05f)));
            g.setColor(new Color(255,255,255,50));
            g.drawArc(cx-r+4,cy-r+4,(r-4)*2,(r-4)*2,90,-360);
            g.setColor(accent);
            g.drawArc(cx-r+4,cy-r+4,(r-4)*2,(r-4)*2,90,
                -(int)Math.round(360*deck.getProgress()));
            // Spinning marker.
            double a=deck.getPlatterAngle();
            int mx=cx+(int)(Math.cos(a)*r*0.82), my=cy+(int)(Math.sin(a)*r*0.82);
            g.setStroke(new BasicStroke(Math.max(2,r*0.03f)));
            g.drawLine(cx,cy,mx,my);
            g.setColor(deck.getScratching()?Color.RED:accent);
            int mr=Math.max(6,(int)(r*0.07));
            g.fillOval(mx-mr,my-mr,mr*2,mr*2);
            // Centre label.
            int lr=(int)(r*0.34);
            g.setColor(deck.getPlaying()?new Color(90,40,140):main.panel);
            g.fillOval(cx-lr,cy-lr,lr*2,lr*2);
            g.setColor(accent); g.setStroke(new BasicStroke(2));
            g.drawOval(cx-lr,cy-lr,lr*2,lr*2);
            g.setColor(main.fg);
            g.setFont(new Font("SansSerif",Font.BOLD,Math.max(20,(int)(r*0.22))));
            String letter=deck.getDeckName().replace("Deck ","");
            FontMetrics fm=g.getFontMetrics();
            g.drawString(letter,cx-fm.stringWidth(letter)/2,cy+fm.getAscent()/3);
            g.setFont(new Font("SansSerif",Font.PLAIN,Math.max(12,(int)(r*0.11))));
            String state=deck.getTrack()==null?"empty":deck.getScratching()?"scratch"
                :deck.getPlaying()?"playing":"paused";
            fm=g.getFontMetrics();
            g.drawString(state,cx-fm.stringWidth(state)/2,cy+(int)(r*0.24));
        }
    }
    JPanel projectTab(){
        JPanel root=vbox(); root.add(head("Project — "+project.getName()));
        JTextField name=new JTextField(project.getName(),28);
        root.add(flow(lab("Song name:"),name,btn("Rename Song",e->{pushUndo(); project.setName(name.getText()); changed();})));
        root.add(flow(btn("New Empty Song",e->{if(confirm("Start a new empty song? Current song is autosaved first.")){autosave(); pushUndo();
                withAudioLock(()->{ project=new Project(); project.getPatterns().add(new Pattern("Pattern 1",32,Channel.Companion.defaultChannels()));
                project.getBlocks().add(new Block(0,0)); VocalGridRows.INSTANCE.ensure(project); selPattern=0; selRow=0; newSession(); }); changed();}}),
            btn("New Demo Song",e->{autosave(); pushUndo();
                withAudioLock(()->{ project=DemoProject.INSTANCE.create(); VocalGridRows.INSTANCE.ensure(project); selPattern=0; newSession(); }); changed();}),
            btn("Templates",e->templatesDialog()),
            btn("Guided Tour",e->guidedTour())));
        root.add(head("Save / open"));
        root.add(flow(btn("Save Project…",e->saveProject()),btn("Open Project…",e->openProject()),
            btn("Save Project Bundle ZIP (with vocals/clips)…",e->exportBundle()),
            btn("Load From Other Places…",e->importAny("any"))));
        root.add(head("Load from other places"));
        root.add(flow(btn("Audio Clip…",e->importAny("clip")),btn("Vocal Audio…",e->importAny("vocal")),
            btn("One-Shot Sample For Row…",e->importAny("sample")),btn("MIDI…",e->importAny("midi")),
            btn("Chop Audio Into Steps…",e->importAny("chop")),btn("Project / ZIP…",e->importAny("project"))));
        root.add(lab("Only load sounds you have the right to use."));
        root.add(head("Export"));
        root.add(flow(btn("Export Mix WAV…",e->exportWav()),btn("Export Stems ZIP…",e->exportStems()),
            btn("Export MIDI (song)…",e->exportMidi(true)),btn("Export MIDI (pattern)…",e->exportMidi(false)),
            btn("Export Pattern Loop WAV…",e->exportPatternLoop())));
        root.add(head("Your folders — where things save and load"));
        root.add(lab("Pick a folder for each kind of file. Save and load windows open there from then on, and remember where you last saved or loaded. If a folder is gone (drive unplugged, folder deleted), the window opens in the default folder instead — nothing breaks, just pick a new folder here."));
        for(FolderKind kind:FolderKind.values()){
            String chosen=folderPrefs.chosenFolder(kind);
            String where=chosen!=null?chosen:defaultFolder(kind)+" (default — not chosen yet)";
            root.add(flow(lab(kind.getLabel()+" folder: "+where),
                btn("Choose "+kind.getLabel()+" Folder…",e->chooseFolder(kind)),
                btn("Use Default",e->clearFolder(kind))));
        }
        boolean anyRecent=false;
        for(FolderKind kind:new FolderKind[]{FolderKind.SONG,FolderKind.PROJECT,FolderKind.VOCALS})
            if(!folderPrefs.getRecentFiles().getOrDefault(kind,List.of()).isEmpty()) anyRecent=true;
        if(anyRecent){
            root.add(head("Recent — load again with one tap"));
            for(FolderKind kind:new FolderKind[]{FolderKind.SONG,FolderKind.PROJECT,FolderKind.VOCALS}){
                java.util.List<String> recents=folderPrefs.getRecentFiles().getOrDefault(kind,List.of());
                for(int i=0;i<Math.min(5,recents.size());i++){
                    String path=recents.get(i);
                    String recentName=Paths.get(path).getFileName()==null?path:Paths.get(path).getFileName().toString();
                    root.add(flow(lab(kind.getLabel()+": "+recentName),
                        btn("Load",e->openRecent(kind,path))));
                }
            }
        }
        root.add(head("Audio, MIDI and tools"));
        root.add(flow(btn("Audio Settings (device + buffer)…",e->audioSettingsDialog()),
            btn("MIDI Controller…",e->midiDialog()),
            btn("Freeze Chosen Row To Clip",e->freezeRow()),
            btn("Analyze Mix Loudness",e->analyzeLoudness())));
        root.add(flow(btn("Backup Project Now",e->backupProject()),
            btn("Undo History",e->info("Undo steps saved: "+undoStack.size()
                +"\nRedo steps: "+redoStack.size()
                +"\nAutosave is always on. Ctrl+Z undo, Ctrl+Y redo, Ctrl+S save, Space play/stop.")),
            btn("Keyboard Shortcuts",e->info("Space: play/stop\nCtrl+Z: undo  Ctrl+Y: redo  Ctrl+S: save\n"
                +"A S D F G H J K L ; ' white keys, Q W E R T Y U I O P black keys\nZ/X: octave down/up"))));
        root.add(head("Look"));
        root.add(flow(combo(new String[]{"Violet Dark","Cathedral Gold","Ultraviolet","Blood Red"},0,i->setTheme(i)),
            lab("Theme: "+themeName),
            btn("🎨 Glass Colour — My Own Colour…",e->{
                Color picked=JColorChooser.showDialog(frame,"My own glass colour",accent);
                if(picked!=null){
                    accent=picked;
                    panel=new Color(Math.min(255,picked.getRed()/3+18),
                        Math.min(255,picked.getGreen()/3+12),
                        Math.min(255,picked.getBlue()/3+24));
                    bg=new Color(picked.getRed()/8+10,picked.getGreen()/8+8,picked.getBlue()/8+14);
                    themeName="My Own Colour"; refreshAll();
                    status("Glass colour set to your own colour.");
                }})));
        root.add(head("About"));
        root.add(lab("StaticBlack DAW "+VERSION+" — free for Android (with Synth and DJ Decks), Windows and Linux. 109 instruments, 260 synth sounds, 57 vocal presets, DJ Decks and Synth, offline, no account, no ads. DarkFamiliar is the sold assistant edition."));
        root.add(flow(btn("Donate: Cash App $Zoeflapjacks",e->about()),
            btn("Report a problem (email)",e->reportProblem()),btn("About / Licenses",e->about())));
        root.add(lab("Contact: zoeflapjacks@gmail.com"));
        root.add(lab("Copyright (c) 2026 Bunny Xii — MIT License. Built and tested on Ubuntu 24.04 LTS; Windows/Fedora run-proof still owed."));
        return root;
    }
    void setTheme(int i){
        switch(i){ case 1->{themeName="Cathedral Gold"; bg=new Color(24,18,8); panel=new Color(52,40,16); accent=new Color(255,190,60);}
            case 2->{themeName="Ultraviolet"; bg=new Color(16,8,32); panel=new Color(40,20,70); accent=new Color(170,90,255);}
            case 3->{themeName="Blood Red"; bg=new Color(24,8,10); panel=new Color(54,18,22); accent=new Color(255,50,60);}
            default->{themeName="Violet Dark"; bg=new Color(18,14,22); panel=new Color(34,24,48); accent=new Color(255,60,90);} }
        refreshAll(); status("Look changed to "+themeName+".");
    }
    void templatesDialog(){
        JPanel p=vbox(); p.add(head("Templates — start from a loop, make it yours"));
        for(Pattern lp:Loops.INSTANCE.library())
            p.add(btn(lp.getName()+" template",e->{autosave(); pushUndo();
                withAudioLock(()->{ project=new Project();
                project.setName(lp.getName()); project.getPatterns().add(lp.copy(lp.getName()));
                project.getBlocks().add(new Block(0,0)); VocalGridRows.INSTANCE.ensure(project);
                selPattern=0; newSession(); }); changed(); tabs.setSelectedIndex(0);}));
        JOptionPane.showMessageDialog(frame,scroll(p),"Templates",JOptionPane.PLAIN_MESSAGE);
    }
    void guidedTour(){
        info("Guided Tour\n\n1. Pattern: click squares to make a beat. Each row has its own Vol. Grid 16/32/64 loops; Full holds a 5-minute song.\n"
          +"2. Keys: play with mouse or computer keyboard (A S D F… white, Q W E R… black).\n"
          +"   ● Record My Keys fills the chosen row's chart.\n"
          +"3. Vocals: ● Record Vocals Alone (no music) or ● Record Over Music. Adjust on a vocal row opens the FULL vocal panel on the grid — every filter and voice effect, live. 🎛 Shape on a music row does the same for that sound. Drag blocks to move them.\n"
          +"   Vocal rows sit under the music rows on the Pattern grid (3 to start) — Adjust each row, move/copy/split/trim vocal blocks.\n"
          +"   Select Mode + drag highlights rows; Ctrl+C/X/V/D copy/cut/paste/duplicate, Ctrl+Z undo.\n"
          +"   Pick a monster preset, move Pitch + Tone while it plays. Stack presets as layers (🧱 Voice effect layers): add, reorder, bypass, remove — heard live. Apply / Bake makes a new copy, original kept; layer and bake again.\n"
          +"   🎚 Voice Pitcher (in the layers box): Soft Feminine / Feminine / Masculine / Deep Masculine / Childlike / Monster, plus Aggrotech / Hellektro / Harsh Industrial full-chain variants. Pitch + Formant together, Breathiness, Mix, distortion kind + drive, scream, chorus, echo, reverb, ring-mod, bitcrush, EQ, gate and compression — every knob its own, live, in that one panel.\n"
          +"   Vocal Music Match (big button, Vocals tab + grid vocal panel): one press syncs this vocal row to the grid/tempo, snaps pitch correction to the music's key, and blends tone/space/level to sit with the music. Nothing baked — everything still adjustable, Undo brings it back.\n"
          +"   Voice clip editing (big ✂ panel, Vocals tab + grid vocal panel): pick a part by square numbers, cut/split it, copy just that part, paste it Insert (push later voice), Overwrite (replace underneath) or Overlay (hear both, crossfaded, own volume), take a part out leaving or closing the gap, or Edit This Small Part Only so that piece gets its own preset / Voice Pitcher / pitch while the rest stays the same. The recording is never cut; Undo undoes every edit.\n"
          +"   🎧 Hear Myself Live (big button, Vocals tab + grid vocal panel): hear your microphone through the chosen row's every vocal setting while you tweak them, over the grid if it is playing, and while recording — the take still saves your clean original voice. Headphones best: speakers feed back and squeal.\n"
          +"   ■ Stop Vocals stops just the vocals — music keeps playing.\n"
          +"4. Piano Roll: draw notes. Playlist: arrange patterns into a song.\n"
          +"5. Instruments: 109 sounds + Shape Sound. Effects/Mixer: polish.\n"
          +"6. Synth: 260 free sounds, search + categories, layers/split, record synth over grid+vocals. Keys|Synth switch picks what the computer keyboard plays.\n"
          +"7. Loops: editable starting beats. DJ Decks: two turntables — load this song, saved songs, vocals, exports, samples, clips or recent files, play both, crossfade, cue, hot cues, scratch the platters, sync, EQ/filter, record the DJ mix (decks only). Your song is never changed by the decks. Project: save, load, export, audio/MIDI settings.\n"
          +"   Project → Your folders: choose where Songs, Projects, Vocals and Exports save and load. Each kind remembers its own folder and your recent files; if a folder is gone, the window opens in the default folder instead.\n\n"
          +"Your pattern only changes when YOU change it. Everything autosaves.");
    }
    void reportProblem(){ info("Email zoeflapjacks@gmail.com\nSubject: StaticBlack DAW desktop "+VERSION+" problem report\n"
        +"Say what happened, your system, and the version. Nothing is sent automatically — you send it yourself."); }
    void about(){ info("StaticBlack DAW "+VERSION+" — Free DAW for Android, Windows and Linux\n"
        +"109 instruments · 260 synth sounds · 57 vocal presets · Synth + DJ Decks free on Android and PC/Linux · offline · no account · no ads\n"
        +"DarkFamiliar is the sold assistant edition.\n\n"
        +"Donate: Cash App $Zoeflapjacks\nContact: zoeflapjacks@gmail.com\n"
        +"Report a problem: zoeflapjacks@gmail.com\nCopyright (c) 2026 Bunny Xii — MIT License"); }
    // ---------- playback ----------
    void playPattern(boolean vocals){ session.setMode(PlayMode.PATTERN); session.setPatternIndex(selPattern);
        session.setPatternVocals(vocals); session.clearAuditionOverrides(); session.seekStep(0); startAudio();
        status(vocals?"Playing vocals + grid music together. ■ Stop Vocals stops just the vocals.":"Playing pattern (repeats)."); }
    void playPatternFrom(double step,boolean vocals){ session.setMode(PlayMode.PATTERN); session.setPatternIndex(selPattern);
        session.setPatternVocals(vocals); session.clearAuditionOverrides(); session.seekStep(Math.max(0,step)); startAudio(); }
    void playSong(){ session.setMode(PlayMode.SONG); session.clearAuditionOverrides(); session.seekStep(0); startAudio(); status("Playing the whole song."); }
    void playBoth(){ session.setMode(PlayMode.SONG); session.setMusicOverride(true); session.setVocalsOverride(true); session.seekStep(0); startAudio();
        status("Playing music + all vocal tracks together."); }
    void playJustVocals(){ session.setMode(PlayMode.SONG); session.setMusicOverride(false); session.setVocalsOverride(true); session.seekStep(0); startAudio();
        status("Playing just the vocals."); }
    void playJustMusic(){ session.setMode(PlayMode.SONG); session.setMusicOverride(true); session.setVocalsOverride(false); session.seekStep(0); startAudio();
        status("Playing just the music."); }
    void stopAll(){ transportPlaying=false; decksOnlyAudio=false;
        djMixer.stopBoth();
        session.stopAllNotes(); session.stopVocalPlaybacks();
        // Hear Myself Live is its own switch: stopping the song
        // never silently kills it (and never leaves it running
        // with no output either — the monitor lane keeps the
        // audio thread alive on its own).
        if(hearMyself){ monitorOnlyAudio=true; startAudioThread();
            status("Stopped. 🎧 Hear Myself Live is still ON — tap it in Vocals to stop hearing yourself."); }
        else { playing=false; monitorOnlyAudio=false; status("Stopped."); } }
    /** Song/grid lane start (every existing Play/live caller):
     *  the sequencer lane sounds, decks mix over it if playing. */
    synchronized void startAudio(){
        transportPlaying=true; decksOnlyAudio=false; monitorOnlyAudio=false;
        startAudioThread();
    }
    /** Monitor start: if nothing is playing, run the thread for
     *  the live voice alone — the pattern does not start and is
     *  not changed. If the grid/synth/decks are playing, the
     *  voice simply mixes over them through the same output. */
    synchronized void startMonitorAudio(){
        if(!playing) monitorOnlyAudio=true;
        startAudioThread();
    }
    /** Deck start: if the song lane is not playing, run the
     *  thread for the decks alone — the pattern does not start
     *  and is not changed. If the song is playing, decks just
     *  mix over it through the same output. */
    synchronized void startDeckAudio(){
        if(!playing) decksOnlyAudio=true;
        startAudioThread();
    }
    synchronized void startAudioThread(){
        if(playing){
            // Old thread on its way out: restart once it has
            // actually gone, never run two at once (v3.37).
            if(audioThreadExiting) pendingAudioRestart=true;
            return;
        }
        audioThreadExiting=false;
        final int gen=++audioGen;
        // Warm clip/vocal caches here (UI thread, before the
        // first block) so a dense song's first clip starts do
        // not render whole clips inside audio blocks and chop.
        try{ session.prewarm(); }catch(Throwable ignored){}
        playing=true;
        audioThread=new Thread(()->{
            try{
                // Sample-rate honesty (audit Dec 20): the app
                // renders at 48 kHz. If the device refuses
                // 48 kHz, open it at a rate it accepts and
                // resample the output — never play 48 kHz
                // samples at the wrong rate (wrong pitch/speed).
                SourceDataLine line=null; int deviceRate=48000;
                Exception lastOpenError=null;
                for(int rate:new int[]{48000,44100,88200,96000,32000}){
                    AudioFormat fmt=new AudioFormat(rate,16,2,true,false);
                    try{
                        SourceDataLine candidate;
                        if(audioDeviceName!=null && !audioDeviceName.isEmpty()){
                            Mixer mixer=null;
                            for(Mixer.Info mi:AudioSystem.getMixerInfo())
                                if(mi.getName().equals(audioDeviceName)) mixer=AudioSystem.getMixer(mi);
                            candidate=mixer!=null?(SourceDataLine)mixer.getLine(new DataLine.Info(SourceDataLine.class,fmt))
                                :AudioSystem.getSourceDataLine(fmt);
                        } else candidate=AudioSystem.getSourceDataLine(fmt);
                        // Two blocks of cushion in the line, so
                        // one slow render block does not starve
                        // the device into a glitch (audit Dec 20).
                        // Cushion sized for the biggest adaptive block
                        // (3.32), so growing the block under load
                        // never starves the device.
                        // Cushion: two blocks. While Hear Myself
                        // Live is on, the chosen buffer is the
                        // whole cushion story — no extra hidden
                        // delay between her voice and her ears.
                        int cushionFrames=hearMyself
                            ? LiveMonitor.INSTANCE.blockFrames(audioBufferFrames)*2
                            : Math.max(audioBufferFrames,2048)*2;
                        candidate.open(fmt,cushionFrames*4);
                        line=candidate; deviceRate=rate; break;
                    }catch(Exception e){ lastOpenError=e; }
                }
                if(line==null) throw lastOpenError!=null?lastOpenError
                    :new Exception("No audio output found");
                line.start();
                // Adaptive block size (3.32): start at the chosen
                // buffer; if rendering keeps eating most of the
                // realtime budget on a weak PC, grow the block
                // (a little more latency, no chopping) and shrink
                // back when there is headroom again. The chosen
                // buffer is always the floor.
                int minFrames=Math.max(256,Math.min(4096,audioBufferFrames));
                int frames=minFrames;
                int outFrames=(int)Math.ceil(4096*(double)deviceRate/48000)+2;
                byte[] buf=new byte[outFrames*4]; short[] shorts=new short[4096*2];
                float[] block=new float[4096*2];
                double[] resamplePhase={0.0}; float[] resamplePrev={0f,0f};
                int renderFailures=0;
                double loadEma=0; int hotBlocks=0, coolBlocks=0;
                while(playing&&gen==audioGen){ boolean finished=false;
                    long blockStartNs=System.nanoTime();
                    if(hearMyself&&frames>minFrames) frames=minFrames;
                    try{
                        if(decksOnlyAudio||monitorOnlyAudio){
                            // Decks alone: song lane silent, the
                            // pattern playhead does not move.
                            java.util.Arrays.fill(block,0,frames*2,0f);
                        } else {
                            synchronized(audioLock){
                                session.renderBlockInto(block,frames);
                                finished=session.getPatternFinished();
                            }
                        }
                        renderFailures=0;
                    }catch(Throwable t){
                        // Crash fix (Dec 17 2026): one bad render block
                        // (even an Error like OutOfMemoryError) must
                        // never kill the app. Play silence for this
                        // block and keep going; only give up after
                        // many failures in a row.
                        renderFailures++;
                        java.util.Arrays.fill(block,0,frames*2,0f);
                        if(renderFailures>100){ renderFailures=0;
                            if(djMixer.getAnyPlaying()||capturingDj||hearMyself){
                                decksOnlyAudio=djMixer.getAnyPlaying()||capturingDj;
                                monitorOnlyAudio=hearMyself; transportPlaying=false; }
                            else if(gen==audioGen) playing=false; }
                    }
                    if(finished){ transportPlaying=false;
                        // Full grid done: decks / Hear Myself (if
                        // on) carry on alone instead of the
                        // thread dying under them.
                        if(djMixer.getAnyPlaying()||capturingDj||hearMyself){
                            decksOnlyAudio=djMixer.getAnyPlaying()||capturingDj;
                            monitorOnlyAudio=hearMyself; }
                        else if(gen==audioGen) playing=false;
                        SwingUtilities.invokeLater(()->status.setText("Full grid finished \u2014 whole song played, no loop.")); }
                    // Record Whole Mix hears exactly the song lane,
                    // captured BEFORE the decks are added, so a
                    // whole-mix recording never contains decks.
                    int count=frames*2;
                    // Only allocate/convert for whole-mix capture
                    // when actually capturing: doing it every
                    // block fed the GC on dense songs for nothing.
                    if(capturingMix && mixCapture!=null && !decksOnlyAudio){
                        short[] songShorts=new short[frames*2];
                        for(int i=0;i<count;i++)
                            songShorts[i]=(short)(Math.max(-1,Math.min(1,block[i]))*32767);
                        mixCapture.addBlock(songShorts);
                    }
                    // DJ decks on top, even while the transport is
                    // stopped. Their own block: added to the
                    // output, and Record DJ Mix captures that
                    // block only — never the song.
                    if(djMixer.getAnyPlaying()||capturingDj){
                        float[] deckBlock=djMixer.renderDeckBlock(frames);
                        if(capturingDj&&djCapture!=null){
                            short[] djShorts=new short[frames*2];
                            int dn=Math.min(deckBlock.length,djShorts.length);
                            for(int i=0;i<dn;i++)
                                djShorts[i]=(short)(Math.max(-1,Math.min(1,deckBlock[i]))*32767);
                            djCapture.addBlock(djShorts);
                        }
                        int dn=Math.min(deckBlock.length,count);
                        for(int i=0;i<dn;i++){
                            float v=block[i]+deckBlock[i];
                            block[i]=Float.isFinite(v)?v:0f;
                        }
                    }
                    // Hear Myself Live on top of grid + synth +
                    // decks, through this same output. Added
                    // after whole-mix capture, so a bounce keeps
                    // hearing exactly the song lane as before;
                    // the recorded take taps the raw mic, clean.
                    boolean summedLane=false;
                    if(djMixer.getAnyPlaying()||capturingDj) summedLane=true;
                    if(hearMyself||monitorRing.available()>0){
                        monitorRing.mixInto(block,0,frames,1f);
                        summedLane=true; }
                    // Monitor-only lane with the switch off and
                    // the fade drained: let the thread end.
                    if(monitorOnlyAudio&&!hearMyself&&monitorRing.available()==0
                        &&!djMixer.getAnyPlaying()&&!capturingDj){
                        monitorOnlyAudio=false;
                        if(gen==audioGen) playing=false; }
                    // Song (limited to 0.99) + decks/monitor can
                    // sum past full scale: soft-knee ONLY that
                    // sum. v3.39: the knee used to run on the
                    // song alone too, tanh-crushing everything
                    // over 0.7 — music+vocals distorted live
                    // while the export was clean (live!=export).
                    if(summedLane)
                        for(int i=0;i<count;i++) block[i]=softKnee(block[i]);
                    // Adaptive buffer, measured on the render
                    // work only, never the blocking write.
                    // v3.36 reacts in a block or two: waiting
                    // 24 hot blocks meant half a second of
                    // chopping before the cushion grew. With
                    // Hear Myself Live on, the buffer stays at
                    // the chosen size for latency and the
                    // engine's internal quality thins instead.
                    {
                        double budgetNs=frames*1e9/48000.0;
                        double used=(System.nanoTime()-blockStartNs)/budgetNs;
                        loadEma=loadEma==0?used:loadEma*0.65+used*0.35;
                        int maxFrames=hearMyself?minFrames:4096;
                        if((used>0.95||loadEma>0.65) && frames<maxFrames){
                            if(used>0.95||++hotBlocks>=3){ frames=Math.min(maxFrames,frames*2);
                                hotBlocks=0; coolBlocks=0;
                                final int nf=frames;
                                SwingUtilities.invokeLater(()->status.setText(
                                    "Busy part — audio buffer eased to "+nf
                                    +" frames so it plays smooth, no chopping.")); }
                        } else hotBlocks=0;
                        if(loadEma<0.22 && frames>minFrames){
                            if(++coolBlocks>=480){ frames=Math.max(minFrames,frames/2);
                                coolBlocks=0; }
                        } else coolBlocks=0;
                    }
                    if(deviceRate==48000){
                        for(int i=0;i<count;i++){ short s=(short)(Math.max(-1,Math.min(1,block[i]))*32767);
                            shorts[i]=s; buf[i*2]=(byte)(s&0xff); buf[i*2+1]=(byte)(s>>8); }
                        line.write(buf,0,frames*4);
                    } else {
                        int written=resampleToDevice(block,frames,deviceRate,buf,resamplePhase,resamplePrev);
                        line.write(buf,0,written*4);
                    } }
                try{ line.drain(); }catch(Throwable ignored){}
                try{ line.close(); }catch(Throwable ignored){}
            }catch(Throwable ex){
                // Audio device trouble: stop quietly. Never crash the
                // app from the audio thread — Throwable, not just
                // Exception, so Errors cannot kill it either.
                // Only the current generation may clear state:
                // a stale thread dying must not kill the new play.
                if(gen==audioGen){
                    SwingUtilities.invokeLater(()->status.setText("Audio: "+ex.getMessage()));
                    playing=false; transportPlaying=false; decksOnlyAudio=false;
                    monitorOnlyAudio=false;
                    if(hearMyself){ hearMyself=false; monitorProc.setEnabled(false);
                        session.setExternalVoiceCost(0);
                        SwingUtilities.invokeLater(()->refreshAll()); } }
            }finally{
                synchronized(Main.this){
                    if(gen==audioGen){
                        audioThreadExiting=true;
                        if(pendingAudioRestart){
                            pendingAudioRestart=false;
                            playing=false;
                            startAudioThread();
                        }
                    }
                }
            }
        },"audio"); audioThread.setDaemon(true);
        audioThread.setPriority(Thread.MAX_PRIORITY);
        audioThread.start();
    }
    /** Soft knee above 0.7, ceiling 0.99: loud sums round
     *  off instead of hard-clipping into distortion. */
    static float softKnee(float v){
        if(!Float.isFinite(v)) return 0f;
        if(v>0.7f) return 0.7f+0.29f*Dsp.INSTANCE.fastTanh((v-0.7f)/0.29f);
        if(v<-0.7f) return -(0.7f+0.29f*Dsp.INSTANCE.fastTanh((-v-0.7f)/0.29f));
        return v;
    }
    /** Linear-resample one 48 kHz stereo block to the device
     *  rate, carrying phase + last frame across blocks so
     *  joins do not click. Returns device frames written. */
    static int resampleToDevice(float[] block,int frames,int deviceRate,
            byte[] buf,double[] phase,float[] prev){
        double step=48000.0/deviceRate;
        int out=0;
        while(phase[0]<frames){
            int idx=(int)Math.floor(phase[0]);
            float frac=(float)(phase[0]-idx);
            float l1=block[idx*2], r1=block[idx*2+1];
            float lNext=idx+1<frames?block[(idx+1)*2]:l1;
            float rNext=idx+1<frames?block[(idx+1)*2+1]:r1;
            float l=l1+(lNext-l1)*frac;
            float r=r1+(rNext-r1)*frac;
            short sl=(short)(Math.max(-1,Math.min(1,l))*32767);
            short sr=(short)(Math.max(-1,Math.min(1,r))*32767);
            buf[out*4]=(byte)(sl&0xff); buf[out*4+1]=(byte)(sl>>8);
            buf[out*4+2]=(byte)(sr&0xff); buf[out*4+3]=(byte)(sr>>8);
            out++; phase[0]+=step;
            if(out*4+4>buf.length) break;
        }
        phase[0]-=frames;
        if(frames>0){ prev[0]=block[(frames-1)*2]; prev[1]=block[(frames-1)*2+1]; }
        return out;
    }
    void playFloat(float[] stereo){
        if(stereo==null||stereo.length==0) return;
        // One preview at a time (v3.37): pressing Play again
        // used to stack a second line over the first —
        // two takes at once, staticky. Stop the old one.
        final int gen=++previewGen;
        SourceDataLine old=previewLine;
        if(old!=null){ try{ old.stop(); old.flush(); old.close(); }catch(Throwable ignored){} }
        new Thread(()->{ SourceDataLine line=null;
            try{ AudioFormat fmt=new AudioFormat(48000,16,2,true,false);
            line=AudioSystem.getSourceDataLine(fmt); line.open(fmt); line.start();
            previewLine=line;
            int frames=Math.min(stereo.length/2,48000*600);
            byte[] buf=new byte[frames*4];
            for(int i=0;i<frames*2;i++){ short s=(short)(Math.max(-1,Math.min(1,softKnee(stereo[i])))*32767);
                buf[i*2]=(byte)(s&0xff); buf[i*2+1]=(byte)(s>>8); }
            if(gen==previewGen) line.write(buf,0,buf.length);
            if(gen==previewGen) line.drain();
        }catch(Throwable ex){ if(gen==previewGen) status("Audio: "+ex.getMessage());
        }finally{ if(line!=null){ try{ line.close(); }catch(Throwable ignored){}
            if(previewLine==line) previewLine=null; } } }).start();
    }
    int scaleSnap(int midi){
        if(!scaleLock) return midi;
        int[] scale=switch(scaleName){ case "Major"->new int[]{0,2,4,5,7,9,11};
            case "Harmonic Minor"->new int[]{0,2,3,5,7,8,11};
            case "Dorian"->new int[]{0,2,3,5,7,9,10};
            case "Phrygian"->new int[]{0,1,3,5,7,8,10};
            case "Pentatonic Minor"->new int[]{0,3,5,7,10};
            default->new int[]{0,2,3,5,7,8,10}; };
        int best=midi,bd=99; for(int m=midi-6;m<=midi+6;m++){ int pc=Math.floorMod(m-rootPc,12);
            for(int s:scale) if(pc==s && Math.abs(m-midi)<bd){bd=Math.abs(m-midi);best=m;} }
        return best;
    }
    void noteOn(int midi,float vel){
        midi=scaleSnap(midi);
        if(synthTarget){ synthNoteOn(midi,vel); return; }
        Channel c=channel();
        session.liveNoteOn(c.getInstrument(),midi,vel,selRow); startAudio();
        long now=System.currentTimeMillis();
        if(simpleSession!=null) simpleSession.noteOn(midi,vel,selRow,now);
        if(stepInputOn){ pushUndo(); stepInput.setChannelIndex(selRow); stepInput.writeKey(pattern(),midi,vel,false); changed(); }
        if(recordArm && playing && overdubLayer>=0)
            Overdub.INSTANCE.recordNote(pattern(),selRow,midi,vel,session.getPlayheadStep(),1.0,overdubLayer,quantize);
    }
    void noteOff(int midi){
        midi=scaleSnap(midi);
        if(synthTarget){ synthNoteOff(midi); return; }
        if(sustainOn){ sustained.add(midi); }
        else session.liveNoteOff(channel().getInstrument(),midi);
        if(simpleSession!=null) simpleSession.noteOff(midi,System.currentTimeMillis());
    }
    void installKeys(){
        KeyboardFocusManager.getCurrentKeyboardFocusManager().addKeyEventDispatcher(e->{
            Component focus=KeyboardFocusManager.getCurrentKeyboardFocusManager().getFocusOwner();
            if(focus instanceof JTextField || focus instanceof JTextArea) return false;
            if(e.getID()==KeyEvent.KEY_PRESSED){
                char ch=Character.toLowerCase(e.getKeyChar());
                if(e.isControlDown()){
                    switch(e.getKeyCode()){
                        case KeyEvent.VK_Z->{undo();return true;}
                        case KeyEvent.VK_Y->{redo();return true;}
                        case KeyEvent.VK_S->{saveProject();return true;}
                        case KeyEvent.VK_C->{if(tabs!=null&&tabs.getSelectedIndex()==TAB_PATTERN){copySelection();return true;}}
                        case KeyEvent.VK_X->{if(tabs!=null&&tabs.getSelectedIndex()==TAB_PATTERN){cutSelection();return true;}}
                        case KeyEvent.VK_V->{if(tabs!=null&&tabs.getSelectedIndex()==TAB_PATTERN){pasteSelectedCell();return true;}}
                        case KeyEvent.VK_D->{if(tabs!=null&&tabs.getSelectedIndex()==TAB_PATTERN){duplicateSelectionAction();return true;}}
                        default->{}
                    }
                }
                if(e.getKeyCode()==KeyEvent.VK_DELETE&&tabs!=null&&tabs.getSelectedIndex()==TAB_PATTERN){
                    if(selection!=null) deleteSelectionAction(); else removeBlockAction(); return true; }
                if(ch==' '){ if(transportPlaying) stopAll(); else playPattern(true); return true; }
                if(ch=='z'){octave=Math.max(1,octave-1); refreshAll(); return true;}
                if(ch=='x'){octave=Math.min(7,octave+1); refreshAll(); return true;}
                if(keyMap.containsKey(ch)&&!held.contains(ch)){held.add(ch); noteOn(baseMidi()+keyMap.get(ch),0.9f); return true;}
            } else if(e.getID()==KeyEvent.KEY_RELEASED){
                char ch=Character.toLowerCase(e.getKeyChar());
                if(keyMap.containsKey(ch)){held.remove(ch); noteOff(baseMidi()+keyMap.get(ch)); return true;}
            }
            return false;
        });
    }
    // ---------- Hear Myself Live (v3.35) ----------
    /** Big button + level + plain warning, top of Vocals Record. */
    JPanel hearMyselfPanel(VocalTrack t){
        JPanel box=section("🎧 Hear Myself Live — "+t.getName());
        box.add(flow(bigBtn(hearMyself?"■ Hear Myself Live: ON — tap to stop":"🎧 Hear Myself Live",
                e->toggleHearMyself()),
            lab(hearMyself
                ? "ON: sing and tweak every vocal setting on "+t.getName()+" — heard right away, over the grid too. Mic level "
                    +Math.round(monitorInputPeak*100)+"%."
                : "Hear your microphone through this row's every vocal setting while you tweak them.")));
        box.add(lab("⚠ Headphones best. With speakers the mic hears your voice coming back and it can squeal (feedback) — start low, mic away from speakers."));
        box.add(sliderRow("Hear Myself level",0,1.5,hearMyselfLevel,v->hearMyselfLevel=(float)v));
        box.add(lab("Uses your Audio Settings buffer ("+audioBufferFrames+" frames, about "
            +LiveMonitor.INSTANCE.approxLatencyMs(audioBufferFrames)
            +" ms voice-to-ears), microphone and output device."));
        box.add(lab("Recording while it is on still saves your clean original voice. "
            +"Reverse is heard forward live (a voice cannot be reversed before it is sung); the take and bake still reverse."));
        return box;
    }
    void toggleHearMyself(){
        if(hearMyself){
            hearMyself=false; monitorProc.setEnabled(false);
            session.setExternalVoiceCost(0);
            status("Hear Myself Live off. Your pattern did not change.");
            refreshAll(); return;
        }
        if(!hearMyselfWarned){
            if(!confirm(LiveMonitor.HEADPHONE_WARNING
                +"\n\nTurn on Hear Myself Live through "+track().getName()+"?")) return;
            hearMyselfWarned=true;
        }
        hearMyself=true; monitorProc.setEnabled(true); monitorRing.clear();
        startMonitorAudio();
        // If a take is already recording, that mic stream feeds
        // the monitor too — never open the mic twice.
        if(!micRecording) startMonitorMicThread();
        status("🎧 Hear Myself Live ON through "+track().getName()
            +" — every vocal setting on this row, live while you tweak. Buffer "
            +audioBufferFrames+" frames (about "
            +LiveMonitor.INSTANCE.approxLatencyMs(audioBufferFrames)
            +" ms). Headphones best; tap the button again to stop.");
        refreshAll();
    }
    /** Open the chosen microphone (Audio Settings input device
     *  respected; system default when none chosen). */
    TargetDataLine openMicLine() throws Exception {
        AudioFormat fmt=new AudioFormat(48000,16,1,true,false);
        TargetDataLine mic;
        if(audioInputDeviceName!=null && !audioInputDeviceName.isEmpty()){
            Mixer mixer=null;
            for(Mixer.Info mi:AudioSystem.getMixerInfo())
                if(mi.getName().equals(audioInputDeviceName)) mixer=AudioSystem.getMixer(mi);
            mic=mixer!=null?(TargetDataLine)mixer.getLine(new DataLine.Info(TargetDataLine.class,fmt))
                :AudioSystem.getTargetDataLine(fmt);
        } else mic=AudioSystem.getTargetDataLine(fmt);
        int block=LiveMonitor.INSTANCE.blockFrames(audioBufferFrames);
        mic.open(fmt,block*4); // two blocks of cushion, no more
        return mic;
    }
    /** One raw mic block, shared: the recording tap keeps the
     *  clean original; the monitor hears it through the chosen
     *  row's current stack (read fresh, so tweaks land on the
     *  very next block). Never touches the pattern. */
    void feedMicBlock(float[] mono,int n){
        if(recTapActive){
            synchronized(micTapLock){
                int room=Math.max(0,48000*300-recTapLen);
                int take=Math.min(n,room);
                if(recTapLen+take>recTapBuf.length){
                    float[] bigger=new float[Math.max(recTapBuf.length*2,recTapLen+take)];
                    System.arraycopy(recTapBuf,0,bigger,0,recTapLen); recTapBuf=bigger;
                }
                System.arraycopy(mono,0,recTapBuf,recTapLen,take); recTapLen+=take;
            }
        }
        if(hearMyself||!monitorProc.fadedOut()){
            try{
                Project proj=project;
                java.util.List<VocalTrack> tracks=proj.getVocalTracks();
                int trackCount=tracks.size();
                if(trackCount<=0) return;
                VocalTrack t=tracks.get(Math.max(0,Math.min(selTrack,trackCount-1)));
                if(t==null) return;
                java.util.List<VocalEffectLayer> layers=
                    VocalStack.INSTANCE.effective(t);
                // Tell the grid session what the live voice
                // costs so dense grid + voice thins in time.
                int activeLayers=0;
                for(VocalEffectLayer l:layers) if(!l.getBypass()) activeLayers++;
                session.setExternalVoiceCost(hearMyself?activeLayers*16+6:0);
                if(monitorOutBuf.length<n*2) monitorOutBuf=new float[n*2];
                monitorProc.processBlock(mono,0,n,layers,
                    proj.getBpm(),t.getVolume(),t.getPan(),hearMyselfLevel,hearOriginal,monitorOutBuf,0);
                monitorInputPeak=monitorProc.getInputPeak();
                monitorRing.write(monitorOutBuf,0,n);
            }catch(Throwable ignored){ /* one bad block: silence, never crash */ }
        }
    }
    /** Mic stream owned by the monitor. Keeps running while a
     *  recording tap needs it, even if Hear Myself is switched
     *  off mid-take, so the take is never cut short. */
    synchronized void startMonitorMicThread(){
        if(monitorThread!=null&&monitorThread.isAlive()){
            // Might be on its way out (rapid toggle): its
            // finally restarts it if still needed (v3.37),
            // instead of Hear Myself silently having no mic.
            pendingMonitorRestart=true;
            return;
        }
        pendingMonitorRestart=false;
        final int gen=++monitorGen;
        monitorThread=new Thread(()->{
            TargetDataLine mic=null;
            try{
                mic=openMicLine(); mic.start();
                int block=LiveMonitor.INSTANCE.blockFrames(audioBufferFrames);
                byte[] b=new byte[block*2]; float[] mono=new float[block];
                while(gen==monitorGen&&(hearMyself||recTapActive||!monitorProc.fadedOut())){
                    int want=block*2, got=0;
                    while(got<want&&gen==monitorGen&&(hearMyself||recTapActive||!monitorProc.fadedOut())){
                        int n=mic.read(b,got,want-got);
                        if(n<=0) break;
                        got+=n;
                    }
                    int frames=got/2;
                    if(frames<=0) continue;
                    for(int i=0;i<frames;i++)
                        mono[i]=((b[i*2]&0xff)|(b[i*2+1]<<8))/32768f;
                    feedMicBlock(mono,frames);
                }
            }catch(Throwable ex){
                if(gen==monitorGen){
                    boolean wasRecording=recTapActive;
                    hearMyself=false; monitorProc.setEnabled(false);
                    session.setExternalVoiceCost(0);
                    SwingUtilities.invokeLater(()->{
                        status("Microphone: "+ex.getMessage()
                            +" — check mic permission / another app using it."
                            +(wasRecording?" The take so far is kept — tap ■ Stop — Keep This Take.":""));
                        refreshAll(); });
                }
            }finally{
                if(mic!=null) try{ mic.stop(); mic.close(); }catch(Throwable ignored){}
                synchronized(Main.this){
                    if(gen==monitorGen){
                        monitorThread=null;
                        if(pendingMonitorRestart&&(hearMyself||recTapActive)){
                            pendingMonitorRestart=false;
                            startMonitorMicThread();
                        }
                    }
                }
            }
        },"hear-myself-mic");
        monitorThread.setDaemon(true);
        monitorThread.setPriority(Thread.MAX_PRIORITY-1);
        monitorThread.start();
    }
    // ---------- microphone: vocals + beatbox ----------
    void startMic(String kind){
        if(micRecording){ status("Already recording — tap ■ Stop — Keep This Take first."); return; }
        final int gen=++micGen;
        micKind=kind; micRecording=true;
        // Hear Myself already owns the mic stream: this take taps
        // the raw voice from it instead of opening the mic twice.
        micTapMode=hearMyself||(monitorThread!=null&&monitorThread.isAlive());
        synchronized(micTapLock){ recTapLen=0; }
        recTapActive=false;
        VocalGridRows.INSTANCE.ensure(project);
        recTrackIndex=Math.max(0,Math.min(selTrack,project.getVocalTracks().size()-1));
        recFromTab=tabs==null?TAB_VOCALS:tabs.getSelectedIndex();
        recStartStep=selStep; recStartCaptured=false;
        boolean over=kind.equals("vocalOver");
        if(kind.equals("vocalAlone")){ stopAll(); recStartCaptured=true; }
        if(over){
            if(playing){ recStartStep=Math.floor(session.getPlayheadStep()); }
            else playPatternFrom(selStep,true);
            // With a count-in, the playhead where singing actually
            // starts is captured after the count-in (mic thread).
            recStartCaptured=!vocalOverCountIn;
            if(recStartCaptured&&playing) recStartStep=Math.floor(session.getPlayheadStep());
        }
        if(kind.equals("beatbox")){ playPattern(false); recStartStep=0; recStartCaptured=true; }
        status(kind.equals("beatbox")?"● Beatbox It — mouth beat now (boom=Kick, ka=Snare, tss=Hat). Tap ■ Stop when done."
            :over?"● Recording vocals over music — sing! Tap ■ Stop — Keep This Take when done."
            :"● Recording vocals alone (NO music) — sing! Tap ■ Stop — Keep This Take when done.");
        refreshAll();
        micThread=new Thread(()->{
            try{
                boolean ci=kind.equals("vocalAlone")?vocalAloneCountIn:kind.equals("vocalOver")?vocalOverCountIn:beatboxMetronome;
                if(ci){ long beatMs=(long)(60000/project.getBpm());
                    for(int i=0;i<4&&micRecording;i++){ status("Count-in: "+(i+1)+" of 4…"); Toolkit.getDefaultToolkit().beep(); Thread.sleep(beatMs); } }
                if(!recStartCaptured){
                    recStartStep=playing?Math.floor(session.getPlayheadStep()):selStep;
                    recStartCaptured=true;
                }
                if(micTapMode){
                    // Shared stream: count-in was heard live but
                    // not recorded; the tap starts exactly here.
                    synchronized(micTapLock){ recTapLen=0; }
                    recTapActive=true;
                    if(monitorThread==null||!monitorThread.isAlive())
                        startMonitorMicThread();
                    long end=System.currentTimeMillis()+300000;
                    while(micRecording&&System.currentTimeMillis()<end)
                        Thread.sleep(25);
                    recTapActive=false;
                    float[] mono;
                    synchronized(micTapLock){
                        mono=java.util.Arrays.copyOf(recTapBuf,recTapLen);
                        recTapLen=0;
                    }
                    SwingUtilities.invokeLater(()->{ if(gen==micGen) finishMic(kind,mono); });
                    return;
                }
                TargetDataLine mic=openMicLine(); mic.start();
                int block=LiveMonitor.INSTANCE.blockFrames(audioBufferFrames);
                ByteArrayOutputStream out=new ByteArrayOutputStream(); byte[] b=new byte[block*2];
                float[] blockMono=new float[block];
                long end=System.currentTimeMillis()+300000;
                while(micRecording&&System.currentTimeMillis()<end){
                    int n=mic.read(b,0,b.length);
                    if(n>0){ out.write(b,0,n);
                        // Hear Myself switched on mid-take hears
                        // this same stream — mic opened once.
                        int frames=n/2;
                        for(int i=0;i<frames;i++)
                            blockMono[i]=((b[i*2]&0xff)|(b[i*2+1]<<8))/32768f;
                        feedMicBlock(blockMono,frames);
                    }
                }
                mic.stop(); mic.close();
                byte[] raw=out.toByteArray(); float[] mono=new float[raw.length/2];
                for(int i=0;i<mono.length;i++) mono[i]=((raw[i*2]&0xff)|(raw[i*2+1]<<8))/32768f;
                SwingUtilities.invokeLater(()->{ if(gen==micGen) finishMic(kind,mono); });
            }catch(Exception ex){ if(gen==micGen){ micRecording=false; SwingUtilities.invokeLater(()->{status("Microphone: "+ex.getMessage()+" — check mic permission / another app using it."); refreshAll();}); } }
        },"mic"); micThread.setDaemon(true); micThread.start();
    }
    void stopMic(){ micRecording=false; status("Saving take…"); }
    void finishMic(String kind,float[] mono){
        micRecording=false;
        if(mono.length<4800){ status("That take was too short — nothing saved."); refreshAll(); return; }
        pushUndo();
        if(kind.equals("beatbox")){
            BeatboxResult res=Beatbox.INSTANCE.analyse(mono);
            if(res.getHits().isEmpty()){ status(res.getGuidance()); refreshAll(); return; }
            BeatboxLayer layer=Beatbox.INSTANCE.applyToPattern(project,pattern(),res.getHits(),beatboxBars,1f,0f,beatboxRows,"Beatbox layer");
            if(beatboxKeepClip){ String file="Beatbox "+System.currentTimeMillis()%100000+".wav";
                vocalAudio.put(file,mono); saveAudioFile("vocals",file,mono,1);
                VocalClip keep=new VocalClip(file,0,VocalPreset.CLEAN,0.9f,VocalChain.INSTANCE.paramsFor(VocalPreset.CLEAN),track().getId(),false,false);
                keep.setDurationSteps(VocalGridRows.INSTANCE.durationStepsFor(mono.length,project.getBpm()));
                project.getVocalClips().add(keep); }
            newSession(); changed(); tabs.setSelectedIndex(0);
            status("Beatbox filled the blocks: "+res.getHits().size()+" hits ("+layer.getName()+"). "+res.getGuidance());
            return;
        }
        VocalGridRows.INSTANCE.ensure(project);
        int row=Math.max(0,Math.min(recTrackIndex,project.getVocalTracks().size()-1));
        VocalTrack t=project.getVocalTracks().get(row);
        String suggested=VocalNaming.INSTANCE.suggestedTakeName(t.getName(),TrackMix.INSTANCE.takesOn(project,t.getId()).size()+1);
        String name=ask("Name this vocal take:",suggested); if(name==null) name=suggested;
        String file=name.replaceAll("[^A-Za-z0-9 _-]","")+".wav";
        vocalAudio.put(file,mono); saveAudioFile("vocals",file,mono,1);
        VocalClip take=new VocalClip(file,0,t.getPreset(),0.9f,t.getParams().copy(),t.getId(),false,false);
        VocalGridRows.INSTANCE.placeRecording(project,take,row,recStartStep,mono.length);
        selTrack=row; vocalRowSelected=true; selVocalClip=take;
        selStep=(int)Math.floor(take.startStep(project.getStepsPerBar()));
        newSession(); changed();
        tabs.setSelectedIndex(recFromTab==TAB_PATTERN?TAB_PATTERN:TAB_VOCALS);
        status("Saved vocal take: "+name+" on "+t.getName()+" at step "+(selStep+1)
            +" ("+Math.round(take.getDurationSteps())+" steps long). ▶ Play Both to hear it with the music. Your pattern did not change.");
    }
    void startWholeMix(){
        if(capturingMix){ stopWholeMix(); return; }
        mixCapture=new MixCapture(); mixCapture.start(); capturingMix=true;
        playBoth(); status("● Recording the whole mix — grid music and ALL vocal tracks together. Tap ■ Stop — Save Whole Mix when done (up to 5 minutes).");
        refreshAll();
    }
    void stopWholeMix(){
        if(!capturingMix||mixCapture==null) return; capturingMix=false;
        float[] stereo=mixCapture.stopToStereoFloat(); stopAll();
        if(stereo.length<9600){ status("Nothing was recorded. Tap ● Record Whole Mix and let it play."); refreshAll(); return; }
        pushUndo();
        String suggested=VocalNaming.INSTANCE.suggestedMixName(project.getName());
        String name=ask("Name this whole-mix recording ("+(stereo.length/96000)+" seconds):",suggested);
        if(name==null) name=suggested;
        float[] mono=new float[stereo.length/2];
        for(int i=0;i<mono.length;i++) mono[i]=(stereo[i*2]+stereo[i*2+1])/2f;
        String file=name.replaceAll("[^A-Za-z0-9 _-]","")+".wav";
        vocalAudio.put(file,mono); saveAudioFile("vocals",file,mono,1);
        VocalClip mixClip=new VocalClip(file,0,VocalPreset.CLEAN,0.9f,VocalChain.INSTANCE.paramsFor(VocalPreset.CLEAN),track().getId(),false,false);
        mixClip.setDurationSteps(VocalGridRows.INSTANCE.durationStepsFor(mono.length,project.getBpm()));
        project.getVocalClips().add(mixClip); selVocalClip=mixClip;
        newSession(); changed(); status("Whole mix saved in My Vocals on "+track().getName()+": "+name);
    }
    // ---------- files: import / export ----------
    // Your folders (v3.23): Songs, Projects, Vocals and Exports
    // each open in their own chosen folder, remember recent
    // files/folders, and fall back plainly to the default folder
    // (inside ~/DarkToneDAWLite) when a remembered folder is gone.
    Path defaultFolder(FolderKind kind){ return homeDir().resolve(kind.getDefaultSub()); }
    Path folderPrefsFile(){ return homeDir().resolve("folders.txt"); }
    void loadFolderPrefs(){ try{ Path f=folderPrefsFile();
        if(Files.exists(f)){ String text=Files.readString(f);
            folderPrefs=FolderPrefs.Companion.decode(text);
            // Same existing settings file also carries the Synth
            // Key Height choice (v3.38); absent line = Full.
            synthKeyHeightTwoThirds=parseSynthKeyHeight(text); }
        }catch(Throwable ignored){ folderPrefs=new FolderPrefs(); } }
    void persistFolderPrefs(){ try{ Files.createDirectories(homeDir());
        Files.writeString(folderPrefsFile(),
            FolderPrefs.Companion.encode(folderPrefs)
            +synthKeyHeightSettingLine(synthKeyHeightTwoThirds)+"\n");
        }catch(Throwable ignored){} }
    /** Synth Key Height (v3.38): Full keeps the usual height;
     *  2/3 is two thirds of it, with a floor so the note-name
     *  and computer-key letters on the keys always fit. */
    static int synthKeyHeightFor(int fullHeight, boolean twoThirds){
        if(!twoThirds) return fullHeight;
        return Math.max(60, Math.round(fullHeight*2f/3f));
    }
    static String synthKeyHeightLabel(boolean twoThirds){
        return twoThirds ? "Key Height: 2/3" : "Key Height: Full";
    }
    static String synthKeyHeightSettingLine(boolean twoThirds){
        return "synth-key-height " + (twoThirds ? "2/3" : "full");
    }
    /** Forgiving like the folder lines: only an exact
     *  "synth-key-height 2/3" line turns 2/3 on. */
    static boolean parseSynthKeyHeight(String text){
        if(text==null) return false;
        for(String raw : text.split("\\R")){
            String line=raw.trim();
            if(line.equals("synth-key-height 2/3")) return true;
            if(line.equals("synth-key-height full")) return false;
        }
        return false;
    }
    String startFolderPath(FolderKind kind){
        Path def=defaultFolder(kind);
        try{ Files.createDirectories(def); }catch(Exception ignored){}
        kotlin.jvm.functions.Function1<String,Boolean> isDir=p->{
            try{ return Files.isDirectory(Paths.get(p)); }catch(Exception e){ return false; } };
        if(folderPrefs.fellBack(kind,def.toString(),isDir))
            status("Your "+kind.getLabel()+" folder is not there any more, so this window opened in "
                +def+" instead. Pick a new folder in Project → Your folders whenever you like.");
        return folderPrefs.startFolder(kind,def.toString(),isDir);
    }
    void rememberFile(FolderKind kind,File f){
        folderPrefs=folderPrefs.withRecentFile(kind,f.getAbsolutePath()); persistFolderPrefs(); }
    void chooseFolder(FolderKind kind){
        JFileChooser fc=new JFileChooser(startFolderPath(kind));
        fc.setFileSelectionMode(JFileChooser.DIRECTORIES_ONLY);
        fc.setDialogTitle("Choose your "+kind.getLabel()+" folder");
        if(fc.showOpenDialog(frame)!=JFileChooser.APPROVE_OPTION) return;
        File dir=fc.getSelectedFile(); if(dir==null) return;
        folderPrefs=folderPrefs.withChosen(kind,dir.getAbsolutePath()); persistFolderPrefs();
        if(kind==FolderKind.VOCALS){ loadSavedAudio(); newSession(); }
        refreshAll();
        status(kind.getLabel()+" will save and load from "+dir.getAbsolutePath()+" from now on.");
    }
    void clearFolder(FolderKind kind){
        folderPrefs=folderPrefs.withChosen(kind,null); persistFolderPrefs(); refreshAll();
        status(kind.getLabel()+" folder is back to the default: "+defaultFolder(kind));
    }
    void openRecent(FolderKind kind,String path){
        File f=new File(path);
        if(!f.isFile()){
            folderPrefs=folderPrefs.withoutRecentFile(kind,path); persistFolderPrefs(); refreshAll();
            status("That file is not there any more: "+path+" — taken off Recent. Nothing else changed.");
            return;
        }
        rememberFile(kind,f);
        if(kind==FolderKind.SONG) openProjectFile(f);
        else if(kind==FolderKind.VOCALS) importFile("vocal",f);
        else importFile("project",f);
    }
    File pick(boolean save,FolderKind kind,String suggested,String title){
        String start=startFolderPath(kind);
        JFileChooser fc=new JFileChooser(start);
        fc.setDialogTitle(title);
        if(suggested!=null) fc.setSelectedFile(new File(start,suggested));
        int r=save?fc.showSaveDialog(frame):fc.showOpenDialog(frame);
        if(r!=JFileChooser.APPROVE_OPTION) return null;
        File f=fc.getSelectedFile(); if(f==null) return null;
        if(save&&suggested!=null&&!f.getName().contains(".")){
            int dot=suggested.lastIndexOf('.');
            if(dot>0) f=new File(f.getParentFile(),f.getName()+suggested.substring(dot));
        }
        if(save&&f.exists()&&!confirm(f.getName()+" is already in that folder. Replace it?")) return null;
        rememberFile(kind,f);
        return f;
    }
    void saveAudioFile(String sub,String file,float[] samples,int channels){
        // Recorded vocals go in your chosen Vocals folder (v3.23);
        // if that folder cannot be made, the default folder is
        // used instead so a take is never lost.
        Path dir=homeDir().resolve(sub);
        if(sub.equals("vocals")){
            String chosen=folderPrefs.chosenFolder(FolderKind.VOCALS);
            if(chosen!=null) dir=Paths.get(chosen);
        }
        try{ Files.createDirectories(dir); writeWav(dir.resolve(file),samples,channels); }
        catch(Exception e){
            try{ Path def=homeDir().resolve(sub); Files.createDirectories(def);
                writeWav(def.resolve(file),samples,channels); }catch(Exception ignored){}
        }
    }
    static void writeWav(Path path,float[] interleaved,int channels) throws IOException {
        Files.write(path,WavIO.INSTANCE.writeInterleaved(interleaved,48000,channels));
    }
    void saveProject(){ File f=pick(true,FolderKind.SONG,
            FolderPrefs.Companion.safeFileName(project.getName(),"json"),"Save Song"); if(f==null)return;
        try{ Files.writeString(f.toPath(),ProjectIO.INSTANCE.save(project));
            status("Saved song "+f.getName()+" in "+f.getParent()); }
        catch(Exception e){ status(e.getMessage()); } }
    void openProject(){ File f=pick(false,FolderKind.SONG,null,"Load Song"); if(f==null)return;
        openProjectFile(f); }
    void openProjectFile(File f){
        try{ autosave(); pushUndo(); String json=Files.readString(f.toPath());
            withAudioLock(()->{ project=ProjectIO.INSTANCE.load(json);
            VocalGridRows.INSTANCE.ensure(project); selPattern=0; newSession(); }); changed(); status("Opened "+f.getName()); }
        catch(Exception e){ status("Could not open that project: "+e.getMessage()); } }
    void importAny(String purpose){
        FolderKind kind=purpose.equals("vocal")?FolderKind.VOCALS:FolderKind.PROJECT;
        String title=purpose.equals("vocal")?"Load Vocal Audio"
            :purpose.equals("project")?"Load Project / ZIP":"Load From Other Places";
        File f=pick(false,kind,null,title); if(f==null)return;
        importFile(purpose,f);
    }
    void importFile(String purpose,File f){
        new Thread(()->{ try{
            byte[] bytes=Files.readAllBytes(f.toPath()); String name=f.getName();
            ImportKind kind=ImportDetect.INSTANCE.detect(bytes,name);
            SwingUtilities.invokeLater(()->{ try{ handleImport(purpose,name,bytes,kind); }
                catch(Exception e){ status("Could not load "+name+": "+e.getMessage()); } });
        }catch(Exception e){ status("Could not read "+f.getName()+": "+e.getMessage()); } }).start();
    }
    float[] decodeAudioStereo(byte[] bytes,String name) throws Exception {
        if(name.toLowerCase().endsWith(".wav")) return AudioTools.INSTANCE.decodeWavToStereo48k(bytes);
        try(AudioInputStream in=AudioSystem.getAudioInputStream(new ByteArrayInputStream(bytes))){
            AudioFormat base=in.getFormat();
            AudioFormat target=new AudioFormat(AudioFormat.Encoding.PCM_SIGNED,48000,16,2,4,48000,false);
            try(AudioInputStream conv=AudioSystem.getAudioInputStream(target,in)){
                byte[] raw=conv.readAllBytes(); float[] out=new float[raw.length/2];
                for(int i=0;i<out.length;i++) out[i]=((raw[i*2]&0xff)|(raw[i*2+1]<<8))/32768f;
                return out; }
        } catch(Exception e){ throw new Exception("That audio format is not supported here — WAV works best. ("+e.getMessage()+")"); }
    }
    void handleImport(String purpose,String name,byte[] bytes,ImportKind kind) throws Exception {
        pushUndo();
        if(kind==ImportKind.MIDI||purpose.equals("midi")){
            MidiImportResult res=MidiImport.INSTANCE.parse(bytes);
            Map<Integer,InstrumentId> map=new HashMap<>(); Set<Integer> skip=new HashSet<>();
            for(int i=0;i<res.getTracks().size();i++) map.put(i,MidiImport.INSTANCE.suggestInstrument(res.getTracks().get(i)));
            String[] msgBox=new String[1];
            withAudioLock(()->{ msgBox[0]=MidiImport.INSTANCE.applyToProject(project,res,map,skip,MidiImport.Destination.CURRENT_PATTERN,selPattern,true,name);
            newSession(); }); changed(); status(msgBox[0]); return;
        }
        if(kind==ImportKind.ZIP||purpose.equals("project")&&name.toLowerCase().endsWith(".zip")){
            ZipImportResult res=ZipImport.INSTANCE.read(bytes);
            for(ZipEntryData e:res.getMedia()){ try{
                if(e.getName().toLowerCase().endsWith(".wav")){
                    float[] mono=AudioTools.INSTANCE.decodeWavToMono48k(e.getBytes());
                    float[] clipStereo=AudioTools.INSTANCE.decodeWavToStereo48k(e.getBytes());
                    float[] sampleStereo=AudioTools.INSTANCE.decodeWavToStereo48k(e.getBytes());
                    withAudioLock(()->{ vocalAudio.put(e.getName(),mono);
                    clipAudio.put(e.getName(),clipStereo);
                    sampleAudio.put(e.getName(),sampleStereo); });
                    saveAudioFile("vocals",e.getName(),mono,1);
                } }catch(Exception ignored){} }
            if(res.getProjectJson()!=null){
                withAudioLock(()->{ project=ProjectIO.INSTANCE.load(res.getProjectJson());
                VocalGridRows.INSTANCE.ensure(project); selPattern=0; newSession(); }); changed(); status("Project bundle loaded: "+name); }
            else status("Zip loaded ("+res.getMedia().size()+" media files). "+String.join(" ",res.getWarnings()));
            return;
        }
        if(kind==ImportKind.PROJECT_JSON||name.toLowerCase().endsWith(".json")){
            String json=new String(bytes,java.nio.charset.StandardCharsets.UTF_8);
            withAudioLock(()->{ project=ProjectIO.INSTANCE.load(json);
            VocalGridRows.INSTANCE.ensure(project); selPattern=0; newSession(); }); changed(); status("Project loaded: "+name); return;
        }
        // audio
        float[] stereo=decodeAudioStereo(bytes,name);
        String file=name.replaceAll("[^A-Za-z0-9 _.-]",""); if(!file.toLowerCase().endsWith(".wav")) file=file+".wav";
        final String loadFile=file;
        switch(purpose){
            case "vocal"->{ float[] mono=AudioTools.INSTANCE.toMono48k(stereo,2,48000);
                saveAudioFile("vocals",file,mono,1);
                VocalClip loaded=new VocalClip(file,0,track().getPreset(),0.9f,track().getParams().copy(),track().getId(),false,false);
                withAudioLock(()->{ vocalAudio.put(loadFile,mono);
                VocalGridRows.INSTANCE.placeRecording(project,loaded,selTrack,selStep,mono.length);
                selVocalClip=loaded; vocalRowSelected=true;
                newSession(); }); changed(); tabs.setSelectedIndex(TAB_VOCALS);
                status("Vocal loaded into My Vocals on "+track().getName()+" at step "+(selStep+1)+": "+name); }
            case "sample"->{ saveAudioFile("samples",file,stereo,2);
                Channel c=channel();
                withAudioLock(()->{ sampleAudio.put(loadFile,stereo);
                c.setSampleFileName(loadFile); c.setSampleDisplayName(name); c.setSampleRootMidi(60);
                newSession(); }); changed(); status(name+" is now the sample for "+c.displayName()+" (root C4)."); }
            case "chop"->{ float[] mono=AudioTools.INSTANCE.toMono48k(stereo,2,48000);
                Pattern chopped=AudioTools.INSTANCE.chopPattern(name,channel().getInstrument(),mono,16);
                withAudioLock(()->{ project.getPatterns().add(chopped); selPattern=project.getPatterns().size()-1; session.setPatternIndex(selPattern); });
                changed(); tabs.setSelectedIndex(0); status("Chopped "+name+" into steps in a new pattern."); }
            default->{ saveAudioFile("clips",file,stereo,2);
                AudioClip clip=new AudioClip(file,name,0,0.0,0.0,-1.0,1,0.9f,0f,0.0,1.0,false,VocalPreset.CLEAN,
                    VocalChain.INSTANCE.paramsFor(VocalPreset.CLEAN),0f,0f,0f,stereo.length/96000.0,0.0,0.0,false,1.0);
                withAudioLock(()->{ clipAudio.put(loadFile,stereo);
                project.getAudioClips().add(clip); newSession(); }); changed(); tabs.setSelectedIndex(TAB_PLAYLIST);
                status("Audio clip loaded at bar 1: "+name+". Edit Clip to trim/loop/pitch it."); }
        }
    }
    void exportWav(){ File f=pick(true,FolderKind.EXPORTS,
            FolderPrefs.Companion.safeFileName(project.getName()+" mix","wav"),"Export Mix WAV"); if(f==null)return;
        status("Exporting mix…");
        new Thread(()->{ try{ float[] a=Engine.INSTANCE.renderProject(project,vocalAudio,clipAudio,sampleAudio,Map.of());
            var mastered=StudioTools.INSTANCE.master(a,48000,project.getMasterPreset(),project.getExportNormalize(),project.getExportFadeOut());
            writeWav(f.toPath(),mastered.getAudio(),2);
            double pk=0,rms=0; for(float s:mastered.getAudio()){pk=Math.max(pk,Math.abs(s));rms+=(double)s*s;}
            rms=Math.sqrt(rms/Math.max(1,mastered.getAudio().length));
            String loud=String.format("peak %.1f dB, average %.1f dB",
                20*Math.log10(Math.max(pk,1e-6)),20*Math.log10(Math.max(rms,1e-6)));
            SwingUtilities.invokeLater(()->status("Exported mix WAV: "+f.getName()+" ("+loud+").")); }
            catch(Exception e){ SwingUtilities.invokeLater(()->status("Export failed: "+e.getMessage())); } }).start(); }
    void exportPatternLoop(){ File f=pick(true,FolderKind.EXPORTS,
            FolderPrefs.Companion.safeFileName(pattern().getName()+" loop","wav"),"Export Pattern Loop WAV"); if(f==null)return;
        new Thread(()->{ try{ float[] a=Engine.INSTANCE.renderPatternLoop(project,selPattern,4,vocalAudio,clipAudio,sampleAudio);
            writeWav(f.toPath(),a,2); SwingUtilities.invokeLater(()->status("Exported pattern loop WAV.")); }
            catch(Exception e){ SwingUtilities.invokeLater(()->status("Export failed: "+e.getMessage())); } }).start(); }
    void exportStems(){ File f=pick(true,FolderKind.EXPORTS,
            FolderPrefs.Companion.safeFileName(project.getName()+" stems","zip"),"Export Stems ZIP"); if(f==null)return;
        status("Exporting stems…");
        new Thread(()->{ try(ZipOutputStream z=new ZipOutputStream(new BufferedOutputStream(Files.newOutputStream(f.toPath())))){
            addZip(z,"music.wav",Engine.INSTANCE.renderMusicStem(project,vocalAudio,clipAudio,sampleAudio,Map.of()));
            addZip(z,"synth.wav",Engine.INSTANCE.renderSynthStem(project));
            addZip(z,"vocals-all.wav",Engine.INSTANCE.renderVocalStem(project,vocalAudio,clipAudio,sampleAudio));
            addZip(z,"clips.wav",Engine.INSTANCE.renderClipStem(project,vocalAudio,clipAudio,sampleAudio));
            for(VocalTrack t:project.getVocalTracks())
                addZip(z,"vocal-"+t.getName().replaceAll("[^A-Za-z0-9 _-]","")+".wav",
                    Engine.INSTANCE.renderVocalTrackStem(project,t.getId(),vocalAudio,clipAudio,sampleAudio));
            for(int i=0;i<pattern().getChannels().size();i++)
                addZip(z,"row-"+(i+1)+"-"+pattern().getChannels().get(i).displayName().replaceAll("[^A-Za-z0-9 _-]","")+".wav",
                    Engine.INSTANCE.renderStemByIndex(project,i,vocalAudio,clipAudio,sampleAudio,Map.of()));
            SwingUtilities.invokeLater(()->status("Exported stems ZIP: "+f.getName()));
        }catch(Exception e){ SwingUtilities.invokeLater(()->status("Stems failed: "+e.getMessage())); } }).start(); }
    void addZip(ZipOutputStream z,String name,float[] stereo) throws IOException {
        z.putNextEntry(new ZipEntry(name)); z.write(WavIO.INSTANCE.writeInterleaved(stereo,48000,2)); z.closeEntry(); }
    void exportMidi(boolean song){
        int notes=song?MidiExport.INSTANCE.exportableSongNotes(project)
            :MidiExport.INSTANCE.exportablePatternNotes(project,selPattern);
        if(notes==0){ status(song?"This song has no notes yet, so there is nothing to export as MIDI. Nothing was written."
            :"This pattern has no notes yet, so there is nothing to export as MIDI. Nothing was written."); return; }
        File f=pick(true,FolderKind.EXPORTS,
            FolderPrefs.Companion.safeFileName(project.getName()+(song?"":" pattern"),"mid"),
            song?"Export MIDI (song)":"Export MIDI (pattern)"); if(f==null)return;
        try{ Files.write(f.toPath(),song?MidiExport.INSTANCE.exportSong(project):MidiExport.INSTANCE.exportPattern(project,selPattern));
            status("Exported MIDI: "+f.getName()); }catch(Exception e){ status(e.getMessage()); } }
    void exportClip(VocalClip c){ File f=pick(true,FolderKind.VOCALS,
            FolderPrefs.Companion.safeFileName(c.getFileName(),"wav"),"Export Vocal WAV"); if(f==null)return;
        float[] whole=vocalAudio.get(c.getFileName()); if(whole==null){status("That vocal could not be found.");return;}
        VocalTrack owner=trackForClip(c);
        // Export THIS piece: its trimmed part, its fades, and its
        // own effect when it has one — not the whole recording
        // through the row effect.
        float[] a=pieceAudio(c,whole);
        java.util.List<VocalEffectLayer> layers=layersForClip(c,owner);
        new Thread(()->{ try{ float[] out=LiveVocalKt.bakeVocalStack(a,
                layers,project.getBpm(),48000);
            writeWav(f.toPath(),out,2); SwingUtilities.invokeLater(()->status("Exported vocal WAV.")); }
            catch(Exception e){ SwingUtilities.invokeLater(()->status(e.getMessage())); } }).start(); }
    void exportBundle(){ File f=pick(true,FolderKind.PROJECT,
            FolderPrefs.Companion.safeFileName(project.getName()+" bundle","zip"),
            "Save Project Bundle ZIP (with vocals/clips)"); if(f==null)return;
        new Thread(()->{ try{ Map<String,byte[]> media=new HashMap<>();
            vocalAudio.forEach((n,a)->media.put(n,WavIO.INSTANCE.writeInterleaved(a,48000,1)));
            clipAudio.forEach((n,a)->media.putIfAbsent(n,WavIO.INSTANCE.writeInterleaved(a,48000,2)));
            sampleAudio.forEach((n,a)->media.putIfAbsent(n,WavIO.INSTANCE.writeInterleaved(a,48000,2)));
            Files.write(f.toPath(),ZipImport.INSTANCE.writeProjectBundle(project,media));
            SwingUtilities.invokeLater(()->status("Saved project bundle ZIP with vocals/clips."));
        }catch(Exception e){ SwingUtilities.invokeLater(()->status("Bundle failed: "+e.getMessage())); } }).start(); }

    // ---------- Synth tab (v2.4.0, 260 free sounds) ----------
    List<SynthPatch> synthAllSounds(){
        List<SynthPatch> all=new ArrayList<>(SynthPresets.INSTANCE.getALL());
        all.addAll(SynthIO.INSTANCE.decodePatches(project.getSynthUserData()));
        return all;
    }
    List<SynthSong> synthSongs(){ return SynthIO.INSTANCE.decodeSongs(project.getSynthData()); }
    void saveSynthSongs(List<SynthSong> songs){
        project.setSynthData(SynthIO.INSTANCE.encodeSongs(songs)); autosave();
    }
    void synthNoteOn(int midi,float vel){
        // Snapshot the sound now; the key streams from the
        // next audio block (v3.36). Nothing renders ahead, so
        // nothing queues up or gets dropped when sliding.
        SynthPatch patch=synthPatch.copy();
        LayeredSynth layered=(synthLayersOn&&synthLayered!=null)
            ? synthLayered.copy() : null;
        double bpm=project.getBpm();
        SynthKeyState state=new SynthKeyState();
        synchronized(synthKeyStates){ synthKeyStates.put(midi,state); }
        startAudio();
        long id=session.queueLiveSynthVoice(patch,layered,midi,vel,bpm);
        synchronized(state){
            state.bufferId=id;
            if(state.released) session.releaseLiveSynthBuffer(id);
        }
        long now=System.currentTimeMillis();
        if(synthRecording){
            synthHeld.put(midi,new long[]{now});
            synthHeldVel.put(midi,vel);
        }
        if(gridSession!=null) gridSession.noteOn(midi,vel,0,now);
    }
    void synthNoteOff(int midi){
        // The key's own release envelope (v3.36): a short tap
        // is a short note, a held key rings its full release,
        // and sliding tails are counted in the mix gain.
        SynthKeyState state;
        synchronized(synthKeyStates){ state=synthKeyStates.remove(midi); }
        if(state!=null) synchronized(state){
            state.released=true;
            if(state.bufferId>=0) session.releaseLiveSynthBuffer(state.bufferId);
        }
        if(gridSession!=null) gridSession.noteOff(midi,System.currentTimeMillis());
        if(synthRecording && synthHeld.containsKey(midi)){
            long startMs=synthHeld.remove(midi)[0];
            float vel=synthHeldVel.remove(midi);
            double secPerStep=60.0/project.getBpm()/4.0;
            double startStep=(startMs-synthRecordStartMs)/1000.0/secPerStep;
            double lenSteps=Math.max(0.25,(System.currentTimeMillis()-startMs)/1000.0/secPerStep);
            synthRecorded.add(new SynthNote(midi,Math.max(0,startStep),lenSteps,vel));
        }
    }
    void startSynthRecord(boolean overGrid){
        if(gridSession!=null){ status("Already recording keys to the grid — tap ■ Stop — Put In Grid first, then Record Synth. Nothing was changed."); return; }
        if(simpleSession!=null){ status("Already recording keys into the chart — tap Done there first. Nothing was changed."); return; }
        synthTarget=true; synthRecording=true; synthRecordOverGrid=overGrid;
        synthRecorded.clear(); synthHeld.clear(); synthHeldVel.clear();
        synthRecordStartMs=System.currentTimeMillis();
        if(overGrid) playEverythingTogether();
        status(overGrid?"● Recording synth over grid + vocals — play the keys (computer keyboard or mouse). Tap ■ Stop — Save Synth Song when done."
            :"● Recording synth — play the keys. Tap ■ Stop — Save Synth Song when done; it plays with the grid.");
        refreshAll();
    }
    /** Record Keys to Grid: synth keys -> editable blocks on a
     *  dedicated row carrying this exact sound. Timing runs
     *  from the playhead at the project BPM; if nothing is
     *  playing the grid starts from step 1 so notes line up. */
    void startGridRecord(){
        if(synthRecording){ status("Already recording a synth song — tap ■ Stop — Save Synth Song first, then Record Keys to Grid. Nothing was changed."); return; }
        if(simpleSession!=null){ status("Already recording keys into the chart — tap Done there first. Nothing was changed."); return; }
        synthTarget=true;
        gridPatch=synthPatch.copy();
        long now=System.currentTimeMillis();
        gridSession=new SimpleRecordSession(project.getBpm(),selPattern,0,now,0);
        int len=Math.max(1,pattern().getLengthSteps());
        if(transportPlaying){
            double ph=session.getPlayheadStep();
            gridSession.setStartOffsetSteps(((ph%len)+len)%len);
        }else{
            gridSession.setStartOffsetSteps(0);
            playPattern(true);
        }
        status("● Recording keys to the grid — play! Blocks land on their own row (Synth: "
            +gridPatch.getName()+") with this exact sound. Timing: "
            +new String[]{"off, exactly as played","light, halfway to the grid","full, snap to blocks"}[quantize.ordinal()]
            +" at "+Math.round(project.getBpm())+" BPM. Tap ■ Stop — Put In Grid when done.");
        refreshAll();
    }
    /** Next "Synth Recording N" across both save places
     *  (synth songs + grid takes), never reusing a number. */
    String nextSynthRecordingName(){
        List<String> names=new ArrayList<>();
        for(SynthSong song:synthSongs()) names.add(song.getName());
        for(BeatboxLayer layer:project.getBeatboxLayers()) names.add(layer.getName());
        return SynthGridRow.INSTANCE.nextRecordingName(names);
    }
    void finishGridRecord(){
        if(gridSession==null) return;
        List<PlayedKey> played=gridSession.finish(System.currentTimeMillis());
        double bpm=gridSession.getBpm();
        double offset=gridSession.getStartOffsetSteps();
        int patIdx=gridSession.getPatternIndex();
        SynthPatch patch=gridPatch;
        gridSession=null; gridPatch=null;
        if(played.isEmpty()||patch==null){
            status("No keys played — nothing changed and no grid row was added.");
            refreshAll(); return;
        }
        pushUndo();
        String takeName=nextSynthRecordingName();
        SynthGridTakeResult r=SynthGridRow.INSTANCE.applyGridTake(
            project,patIdx,played,bpm,quantize,offset,patch,takeName);
        if(r.getTake()!=null) lastTake=r.getTake();
        if(r.getRowIndex()>=0 && patIdx==selPattern) selRow=r.getRowIndex();
        changed();
        status(takeName+" saved: put "+r.getNotesWritten()+" notes in the grid row \""+r.getRowName()+"\""
            +(r.getCreatedRow()?" (new row)":" (same row as before, blocks added on top)")
            +" — the exact sound is saved in the project, so playback and exports sound like "
            +patch.getName()+". Edit the blocks any time on the Pattern tab."
            +(synthLayersOn&&synthLayered!=null
                ? " Layers stay with Record Synth songs; the grid row keeps the main sound exactly." : ""));
    }
    void finishSynthRecord(){
        synthRecording=false;
        if(synthRecorded.isEmpty()){ status("No synth notes recorded — nothing saved, nothing changed."); refreshAll(); return; }
        pushUndo();
        double end=0; for(SynthNote n:synthRecorded) end=Math.max(end,n.getStartStep()+n.getLengthSteps());
        int len=(int)Math.max(32,Math.ceil(end/16.0)*16);
        // Stop saves straight away in the same place as every
        // synth recording, auto-named Synth Recording 1, 2, 3…
        // — no naming prompt, never overwriting an old take
        // (rename it later in Your synth songs if wanted).
        String name=nextSynthRecordingName();
        SynthSong song=new SynthSong(name,synthPatch.copy(),
            new ArrayList<>(synthRecorded),project.getBpm(),len,0.85f,true,
            synthLayersOn&&synthLayered!=null?synthLayered.copy():null,true);
        List<SynthSong> songs=synthSongs(); songs.add(song); saveSynthSongs(songs);
        changed(); status("Synth song saved: "+name+" ("+synthRecorded.size()+" notes). ▶ Play Everything Together hears it with grid + vocals.");
    }
    void playSynthSongs(){
        List<SynthSong> songs=synthSongs();
        if(songs.isEmpty()){ status("No synth songs yet. ● Record Synth first."); return; }
        session.stopSynthPlaybacks();
        int n=0;
        for(SynthSong s:songs) if(s.getTogether()){
            session.queueSynthBuffer(DesktopSynth.INSTANCE.renderSong(s,project.getBpm()),s.getLoop()); n++;
        }
        startAudio(); status("Playing "+n+" synth song(s). ■ Stop Synth Songs stops just the synth.");
    }
    void playEverythingTogether(){
        session.setMode(PlayMode.SONG); session.clearAuditionOverrides();
        session.seekStep(0); playSynthSongs(); startAudio();
        status("Playing everything together: grid + vocals + synth songs.");
    }
    /** Big, easy-to-hit button for the Synth tab's main choices. */
    JButton synthPickBtn(String t, ActionListener a){
        JButton b=btn(t,a);
        b.setFont(new Font("SansSerif",Font.BOLD,15));
        b.setMargin(new Insets(8,12,8,12));
        // Measured from the real text so no label (Random Sound
        // included) is ever truncated with "...".
        int textW=b.getFontMetrics(b.getFont()).stringWidth(t)+40;
        b.setPreferredSize(new Dimension(
            Math.max(132,Math.max(textW,b.getPreferredSize().width)),48));
        return b;
    }
    /** Record-bar button: tall enough to hit, red for record so it
     *  stands out instead of blending into the row (Bunny could
     *  not find the record buttons, Dec 20 2026). */
    JButton recordBtn(String t, boolean isRecord, ActionListener a){
        return recordBtn(t,isRecord,false,a);
    }
    JButton recordBtn(String t, boolean isRecord, boolean big, ActionListener a){
        JButton b=btn(t,a);
        b.setFont(new Font("SansSerif",Font.BOLD,big?17:14));
        b.setMargin(new Insets(8,10,8,10));
        int textW=b.getFontMetrics(b.getFont()).stringWidth(t)+36;
        b.setPreferredSize(new Dimension(
            Math.max(textW,b.getPreferredSize().width),big?54:46));
        if(isRecord){ b.setBackground(accent); b.setForeground(Color.WHITE); }
        return b;
    }
    /** Keys fit the window they are in: never wider than the frame
     *  (the old fixed 1380 width ran off the right edge at
     *  1280x720 and 1024x600), never taller than the first screen
     *  leaves room for on the Synth tab. */
    int keysWidth(){
        // Tab area width when laid out (frame size can lag a
        // resize); either way the keyboard never runs off the
        // right edge of the window it is in.
        int w=(tabs!=null&&tabs.getWidth()>0)?tabs.getWidth()-90
            :(frame==null?1380:frame.getWidth()-90);
        return Math.max(640,Math.min(1380,w));
    }
    int synthKeysHeight(){
        int h=(tabs!=null&&tabs.getHeight()>0)?tabs.getHeight()
            :(frame==null?748:frame.getHeight()-152);
        int full = h<=500 ? 100 : h<=620 ? 175 : keyHeight;
        // Key Height toggle (v3.38): 2/3 shrinks just the Synth
        // keys; mouse press/slide (keyAt/paintKeys) already work
        // off the panel's real height, so they follow along.
        return synthKeyHeightFor(full, synthKeyHeightTwoThirds);
    }
    /** Grouped Synth section with a big plain heading. */
    JPanel synthSection(String title){
        JPanel p=section(title);
        p.setAlignmentX(Component.LEFT_ALIGNMENT);
        // Keep the whole tab one readable column (keys are 1380
        // wide): sections never stretch past the window into a
        // sideways scroll.
        p.setMaximumSize(new Dimension(1440,Integer.MAX_VALUE));
        ((TitledBorder)p.getBorder()).setTitleFont(new Font("SansSerif",Font.BOLD,16));
        return p;
    }
    JPanel synthTab(){
        JPanel root=vbox();
        // First screen, no hunting (Bunny, Dec 20 2026: record
        // buttons hard to see, keys off the bottom): picker,
        // both big red record toggles and the whole keyboard
        // fit one screen even at 1024x600. Layers, Morph,
        // sliders and songs scroll below. Nothing was removed:
        // Play Pattern / Play Song / Stop All / Stop Vocals stay
        // in the transport at the top of the window, as before.
        // 1. Pick a sound FIRST. Compact header: the sound
        //    playing now is in the heading, one button row.
        JPanel pick=synthSection("1. Pick a sound — Now playing: "
            +synthPatch.getName()+" ("+synthPatch.getCategory()+")"
            +(synthLayersOn&&synthLayered!=null
                ? " · Layers ON: "+synthLayered.getName() : ""));
        JButton browse=bigBtn("🎹 Browse All 260+ Sounds",
            e->synthBrowserDialog(picked->{synthPatch=picked.copy(); synthTarget=true; changed();
                status("Synth sound: "+synthPatch.getName()+". Play the keys.");}));
        browse.setBackground(accent); browse.setForeground(Color.WHITE);
        browse.setFont(new Font("SansSerif",Font.BOLD,18));
        browse.setPreferredSize(new Dimension(330,50));
        pick.add(flow(browse,
            synthPickBtn("◀ Prev Sound",e->stepSynthSound(-1)),
            synthPickBtn("Next Sound ▶",e->stepSynthSound(1)),
            synthPickBtn("🎲 Random Sound",e->{synthPatch=DesktopSynth.INSTANCE.randomPatch();
                synthTarget=true; changed(); status("Random synth sound: "+synthPatch.getName());}),
            synthPickBtn("Save My Sound",e->{String n=ask("Name your synth sound:",synthPatch.getName());
                if(n!=null){ SynthPatch s=synthPatch.copy(); s.setName(n); s.setCategory("My Sounds");
                    // Copy into a mutable list: with no saved sounds yet
                    // decodePatches hands back a read-only empty list and
                    // mine.add() crashed Save My Sound (found Dec 20 2026
                    // by clicking it in the GUI test).
                    List<SynthPatch> mine=new ArrayList<>(
                        SynthIO.INSTANCE.decodePatches(project.getSynthUserData()));
                    mine.removeIf(x->x.getName().equals(n)); mine.add(s);
                    project.setSynthUserData(SynthIO.INSTANCE.encodePatches(mine));
                    synthPatch=s.copy(); changed(); status("Saved in My Sounds: "+n); }})));
        root.add(pick);
        // 2. Record & play: fixed right under the picker, above
        //    the keys — always on the first screen. Two big red
        //    toggles first: Record Synth saves a synth song that
        //    plays with the grid; Record Keys to Grid writes
        //    editable blocks on a dedicated row carrying this
        //    exact sound. Stop is the same button again.
        JPanel record=synthSection("2. Record & play — right here, above the keys");
        record.add(flow(
            recordBtn(synthRecording?"■ Stop — Save Synth Song":"● Record Synth",true,true,
                e->{ if(synthRecording) finishSynthRecord(); else startSynthRecord(false); }),
            recordBtn(gridSession!=null?"■ Stop — Put In Grid":"● Record Keys to Grid",true,true,
                e->{ if(gridSession!=null) finishGridRecord(); else startGridRecord(); }),
            recordBtn("▶ Play Synth Songs",false,e->playSynthSongs()),
            recordBtn("■ Stop Synth",false,
                e->{session.stopSynthPlaybacks(); status("Synth songs stopped — grid and vocals keep playing.");})));
        JButton recOverGrid=recordBtn("● Record Over Grid",true,e->startSynthRecord(true));
        recOverGrid.setToolTipText("Record a synth song over the grid + vocals");
        record.add(flow(recOverGrid,
            capturingMix
                ? recordBtn("■ Stop — Save Whole Mix",true,e->stopWholeMix())
                : recordBtn("● Record Everything Together",true,e->startWholeMix()),
            recordBtn("▶ Play Everything Together",false,e->playEverythingTogether()),
            lab("Timing:"),
            combo(new String[]{"Off (exactly as played)","Light (halfway to the grid)","Full (snap to blocks)"},
                quantize.ordinal(),i->{quantize=QuantizeStrength.values()[i];
                    status("Timing for Record Keys to Grid: "
                        +new String[]{"off — exactly as played","light — halfway to the grid","full — snap to blocks"}[i]+".");})));
        root.add(record);
        // 3. Play the keys: switch and octave on one line, then
        //    the whole keyboard, note names on the keys.
        JPanel play=synthSection("3. Play the keys");
        JLabel octaveLab=lab("Octave "+octave);
        octaveLab.setFont(new Font("SansSerif",Font.BOLD,16));
        play.add(flow(lab("Computer keyboard plays:"),
            tog("Keys",!synthTarget,on->{synthTarget=!on; refreshAll();
                status(on?"Keys: computer keyboard plays the chosen row.":"Synth: computer keyboard plays the synth.");}),
            tog("Synth",synthTarget,on->{synthTarget=on; refreshAll();
                status(on?"Synth: computer keyboard plays "+synthPatch.getName()+".":"Keys: computer keyboard plays the chosen row.");}),
            synthPickBtn("Octave − (Z)",e->{octave=Math.max(1,octave-1); refreshAll();}),
            octaveLab,
            synthPickBtn("Octave + (X)",e->{octave=Math.min(7,octave+1); refreshAll();}),
            // Key Height toggle (v3.38): one clear button naming
            // the height in use; tap to switch Full <-> 2/3.
            // Saved in the existing settings file right away.
            synthPickBtn(synthKeyHeightLabel(synthKeyHeightTwoThirds),e->{
                synthKeyHeightTwoThirds=!synthKeyHeightTwoThirds;
                persistFolderPrefs(); refreshAll();
                status(synthKeyHeightTwoThirds
                    ? "Synth keys are now 2/3 height — more of the tab fits on screen. Tap Key Height: 2/3 to go back to Full."
                    : "Synth keys are back to Full height.");})));
        play.add(keysPanel(synthKeysHeight()));
        play.add(lab("Computer keyboard: A S D F G H J K L ; ' white keys, Q W E R T Y U I O P black keys, Z/X octave."));
        play.add(lab("The Keys | Synth switch above chooses what they play — only the chosen side sounds."));
        play.add(lab("Hint: Browse All opens every sound — tap one to hear it, then ✓ Use This Sound. Prev / Next step one sound"));
        play.add(lab("at a time, Random surprises you, Save My Sound keeps your tweaks under My Sounds ("+synthAllSounds().size()+" sounds in all)."));
        play.add(lab("● Record Synth (step 2), play the keys, then ■ Stop — Save Synth Song: it saves inside this project"));
        play.add(lab("(Your synth songs at the bottom) and plays together with the grid + vocals. ● Record Keys to Grid instead"));
        play.add(lab("writes editable blocks on their own grid row with this exact sound saved in the project."));
        root.add(play);
        // Layers / split
        JPanel layers=synthSection("Layers / split — up to 4 sounds on one key (optional)");
        layers.add(lab("Stack sounds together, or put one sound on the low keys and another on the high keys. Off = just the one sound from step 1."));
        layers.add(flow(
            tog("Layers ON",synthLayersOn,on->{synthLayersOn=on;
                if(on&&synthLayered==null) synthLayered=DesktopSynth.INSTANCE.layeredPresets().get(0);
                refreshAll();}),
            synthPickBtn("Layered Sound ▾",e->{
                List<LayeredSynth> presets=DesktopSynth.INSTANCE.layeredPresets();
                String[] names=presets.stream().map(LayeredSynth::getName).toArray(String[]::new);
                String pickName=(String)JOptionPane.showInputDialog(frame,"Layered / split sound",
                    "Layers",JOptionPane.PLAIN_MESSAGE,null,names,names[0]);
                if(pickName!=null) for(LayeredSynth ls:presets) if(ls.getName().equals(pickName)){
                    synthLayered=ls.copy(); synthLayersOn=true; synthTarget=true; changed();
                    status("Layered sound: "+pickName+". Play the keys."); }}),
            lab(synthLayered==null?"No layered sound chosen yet":
                synthLayered.getName()+" ("+synthLayered.getLayers().size()+" layers)")));
        if(synthLayered!=null){
            for(int i=0;i<synthLayered.getLayers().size();i++){
                SynthLayer layer=synthLayered.getLayers().get(i); final int idx=i;
                layers.add(flow(lab("Layer "+(i+1)+": "+layer.getPatch().getName()
                        +" keys "+layer.getZoneLow()+"–"+layer.getZoneHigh()),
                    synthPickBtn("Sound ▾",e->synthBrowserDialog(picked->{
                        synthLayered.getLayers().get(idx).setPatch(picked.copy());
                        changed(); status("Layer "+(idx+1)+" is now "+picked.getName());})),
                    tog("On",layer.getEnabled(),on->{layer.setEnabled(on); autosave();})));
                layers.add(flow(
                    synthPickBtn("Split Low (up to B3)",e->{layer.setZoneLow(0); layer.setZoneHigh(59); changed();}),
                    synthPickBtn("Split High (C4 up)",e->{layer.setZoneLow(60); layer.setZoneHigh(127); changed();}),
                    synthPickBtn("Whole Keyboard",e->{layer.setZoneLow(0); layer.setZoneHigh(127); changed();})));
                layers.add(sliderRow("Layer "+(i+1)+" volume",0,1.2,layer.getVolume(),
                    v->layer.setVolume((float)v)));
            }
        }
        root.add(layers);
        // Morph + Mutate (DarkFamiliar parity)
        JPanel morph=synthSection("Morph + Mutate — blend sounds, grow new ones (optional)");
        morph.add(flow(
            synthPickBtn("Morph To: "+(morphTarget==null?"(pick a sound)":morphTarget.getName())+" ▾",
                e->synthBrowserDialog(picked->{morphTarget=picked.copy(); changed();
                    status("Morph target: "+morphTarget.getName()+". Move the Morph slider.");})),
            synthPickBtn("🧬 Mutate This Sound",e->{synthPatch=DesktopSynth.INSTANCE.mutatePatch(synthPatch,0.35f,
                    kotlin.random.Random.Default);
                synthTarget=true; changed();
                status("Mutated: "+synthPatch.getName()+". Play the keys — Save My Sound keeps it.");})));
        morph.add(flow(
            synthPickBtn("Morph Off (back to "+synthPatch.getName()+")",e->{morphAmount=0; refreshAll();})));
        morph.add(sliderRow("Morph amount (0 = this sound, 1 = target)",0,1,morphAmount,v->{
            morphAmount=v;
            if(morphTarget!=null && v>0){
                SynthPatch base=synthPatch;
                synthPatch=DesktopSynth.INSTANCE.morphPatch(base,morphTarget,(float)v);
                synthTarget=true;
            }
        }));
        morph.add(lab("Morph blends every knob toward the target sound; Mutate nudges every knob a little — same family, new creature. Save My Sound (step 1) keeps either one."));
        root.add(morph);
        // Sound shaping: every knob, grouped in plain words.
        JPanel shape=synthSection("Shape this sound — "+synthPatch.getName()+" ("+synthPatch.getCategory()+")");
        shape.add(lab("Every knob is here, grouped in plain words — nothing hidden. Move a slider, then play a key to hear it. Save My Sound (step 1) keeps your version."));
        shape.add(head("Kind of sound"));
        shape.add(flow(
            lab("Osc 1 (main voice):"),combo(Arrays.stream(SynthWave.values()).map(SynthWave::getDisplayName).toArray(String[]::new),
                synthPatch.getWave1().ordinal(),i->{synthPatch.setWave1(SynthWave.values()[i]); autosave();}),
            lab("Osc 2 (second voice):"),combo(Arrays.stream(SynthWave.values()).map(SynthWave::getDisplayName).toArray(String[]::new),
                synthPatch.getWave2().ordinal(),i->{synthPatch.setWave2(SynthWave.values()[i]); autosave();}),
            lab("Filter:"),combo(Arrays.stream(SynthFilterType.values()).map(SynthFilterType::getDisplayName).toArray(String[]::new),
                synthPatch.getFilterType().ordinal(),i->{synthPatch.setFilterType(SynthFilterType.values()[i]); autosave();})));
        shape.add(flow(
            lab("Chord (extra notes):"),combo(Arrays.stream(SynthChord.values()).map(SynthChord::getDisplayName).toArray(String[]::new),
                synthPatch.getChord().ordinal(),i->{synthPatch.setChord(SynthChord.values()[i]); autosave();}),
            lab("Arp (auto notes):"),combo(Arrays.stream(SynthArpMode.values()).map(SynthArpMode::getDisplayName).toArray(String[]::new),
                synthPatch.getArpMode().ordinal(),i->{synthPatch.setArpMode(SynthArpMode.values()[i]); autosave();}),
            lab("LFO (wobble):"),combo(Arrays.stream(SynthLfoTarget.values()).map(SynthLfoTarget::getDisplayName).toArray(String[]::new),
                synthPatch.getLfoTarget().ordinal(),i->{synthPatch.setLfoTarget(SynthLfoTarget.values()[i]); autosave();}),
            lab("Distortion kind:"),combo(Arrays.stream(DistortionType.values()).map(DistortionType::getDisplayName).toArray(String[]::new),
                synthPatch.getDistortionType().ordinal(),i->{synthPatch.setDistortionType(DistortionType.values()[i]); autosave();})));
        shape.add(head("Voices & pitch — what the sound is made of"));
        shape.add(sliderRow("Osc mix (1 ↔ 2)",0,1,synthPatch.getOscMix(),v->synthPatch.setOscMix((float)v)));
        shape.add(sliderRow("Sub bass",0,1,synthPatch.getSubLevel(),v->synthPatch.setSubLevel((float)v)));
        shape.add(sliderRow("Noise",0,1,synthPatch.getNoiseLevel(),v->synthPatch.setNoiseLevel((float)v)));
        shape.add(sliderRow("FM amount",0,1,synthPatch.getFmAmount(),v->synthPatch.setFmAmount((float)v)));
        shape.add(sliderRow("Unison voices",1,7,synthPatch.getUnisonVoices(),v->synthPatch.setUnisonVoices((int)Math.round(v))));
        shape.add(sliderRow("Unison detune width",0,1,synthPatch.getUnisonDetune(),v->synthPatch.setUnisonDetune((float)v)));
        shape.add(sliderRow("Osc 2 pitch (semitones)",-24,24,synthPatch.getOsc2Semitones(),v->synthPatch.setOsc2Semitones((int)Math.round(v))));
        shape.add(sliderRow("Osc 2 detune (cents)",-100,100,synthPatch.getOsc2DetuneCents(),v->synthPatch.setOsc2DetuneCents(v)));
        shape.add(sliderRow("Pulse width",0.05,0.95,synthPatch.getPulseWidth(),v->synthPatch.setPulseWidth((float)v)));
        shape.add(sliderRow("Patch octave",-2,2,synthPatch.getOctave(),v->synthPatch.setOctave((int)Math.round(v))));
        shape.add(sliderRow("Transpose (semitones)",-12,12,synthPatch.getTranspose(),v->synthPatch.setTranspose((int)Math.round(v))));
        shape.add(sliderRow("Glide (portamento)",0,1,synthPatch.getGlide(),v->synthPatch.setGlide((float)v)));
        shape.add(head("Filter — dark to bright"));
        shape.add(sliderRow("Filter cutoff (dark–bright)",0,1,synthPatch.getCutoff(),v->synthPatch.setCutoff((float)v)));
        shape.add(sliderRow("Resonance",0,0.98,synthPatch.getResonance(),v->synthPatch.setResonance((float)v)));
        shape.add(sliderRow("Filter envelope amount",-1,1,synthPatch.getFilterEnvAmount(),v->synthPatch.setFilterEnvAmount((float)v)));
        shape.add(sliderRow("Filter key tracking",0,1,synthPatch.getKeyTrack(),v->synthPatch.setKeyTrack((float)v)));
        shape.add(sliderRow("Filter attack",0.001,2,synthPatch.getFilterAttack(),v->synthPatch.setFilterAttack((float)v)));
        shape.add(sliderRow("Filter decay",0.01,3,synthPatch.getFilterDecay(),v->synthPatch.setFilterDecay((float)v)));
        shape.add(sliderRow("Filter sustain",0,1,synthPatch.getFilterSustain(),v->synthPatch.setFilterSustain((float)v)));
        shape.add(sliderRow("Filter release",0.01,4,synthPatch.getFilterRelease(),v->synthPatch.setFilterRelease((float)v)));
        shape.add(head("Note shape — how each note starts and ends"));
        shape.add(sliderRow("Attack",0.001,2,synthPatch.getAttack(),v->synthPatch.setAttack((float)v)));
        shape.add(sliderRow("Decay",0.01,3,synthPatch.getDecay(),v->synthPatch.setDecay((float)v)));
        shape.add(sliderRow("Sustain",0,1,synthPatch.getSustain(),v->synthPatch.setSustain((float)v)));
        shape.add(sliderRow("Release",0.01,4,synthPatch.getRelease(),v->synthPatch.setRelease((float)v)));
        shape.add(head("Wobble & effects — movement, grit and space"));
        shape.add(sliderRow("LFO speed",0,1,synthPatch.getLfoRate(),v->synthPatch.setLfoRate((float)v)));
        shape.add(sliderRow("LFO depth",0,1,synthPatch.getLfoDepth(),v->synthPatch.setLfoDepth((float)v)));
        shape.add(sliderRow("Distortion",0,1,synthPatch.getDistortion(),v->synthPatch.setDistortion((float)v)));
        shape.add(sliderRow("Chorus",0,1,synthPatch.getChorus(),v->synthPatch.setChorus((float)v)));
        shape.add(sliderRow("Delay echo",0,1,synthPatch.getDelay(),v->synthPatch.setDelay((float)v)));
        shape.add(sliderRow("Reverb",0,1,synthPatch.getReverb(),v->synthPatch.setReverb((float)v)));
        shape.add(head("Volume, pan & playing feel"));
        shape.add(sliderRow("Synth volume",0,1.2,synthPatch.getVolume(),v->synthPatch.setVolume((float)v)));
        shape.add(sliderRow("Pan",-1,1,synthPatch.getPan(),v->synthPatch.setPan((float)v)));
        shape.add(sliderRow("Arp rate (steps)",0.25,4,synthPatch.getArpRateSteps(),v->synthPatch.setArpRateSteps(v)));
        shape.add(sliderRow("Touch sensitivity",0,1,synthPatch.getTouchSensitivity(),v->synthPatch.setTouchSensitivity((float)v)));
        root.add(shape);
        // Synth songs
        JPanel songsBox=synthSection("Your synth songs — saved inside this project");
        List<SynthSong> songs=synthSongs();
        if(songs.isEmpty()) songsBox.add(lab("No synth songs yet. ● Record Synth (step 2, above the keys), play, ■ Stop — it saves here and plays with the grid + vocals."));
        for(int i=0;i<songs.size();i++){
            SynthSong song=songs.get(i); final int idx=i;
            songsBox.add(flow(lab(song.getName()+" — "+song.getPatch().getName()
                    +", "+song.getNotes().size()+" notes"),
                tog("Together",song.getTogether(),on->{List<SynthSong> ss=synthSongs();
                    ss.get(idx).setTogether(on); saveSynthSongs(ss);}),
                synthPickBtn("▶ Play",e->{session.stopSynthPlaybacks();
                    session.queueSynthBuffer(DesktopSynth.INSTANCE.renderSong(song,project.getBpm()),song.getLoop());
                    startAudio(); status("Playing synth song: "+song.getName());}),
                synthPickBtn("Load Sound",e->{synthPatch=song.getPatch().copy();
                    synthLayered=song.getLayered(); synthLayersOn=song.getLayered()!=null;
                    synthTarget=true; changed();})));
            songsBox.add(flow(
                synthPickBtn("Freeze To Clip",e->freezeSynthSong(song)),
                synthPickBtn("Export WAV",e->{File f=pick(true,FolderKind.EXPORTS,
                    FolderPrefs.Companion.safeFileName(song.getName(),"wav"),"Export Synth WAV"); if(f!=null) try{
                    writeWav(f.toPath(),DesktopSynth.INSTANCE.renderSong(song,project.getBpm()),2);
                    status("Exported synth WAV: "+f.getName());}catch(Exception ex){status(ex.getMessage());}}),
                synthPickBtn("Rename",e->{String n=ask("Name:",song.getName()); if(n!=null){
                    List<SynthSong> ss=synthSongs(); ss.get(idx).setName(n);
                    saveSynthSongs(ss); changed();}}),
                synthPickBtn("Delete",e->{if(confirm("Delete synth song "+song.getName()+"?")){
                    pushUndo(); List<SynthSong> ss=synthSongs(); ss.remove(idx);
                    saveSynthSongs(ss); changed();}})));
            songsBox.add(sliderRow(song.getName()+" volume",0,1.2,song.getVolume(),
                v->{List<SynthSong> ss=synthSongs(); if(idx<ss.size()){
                    ss.get(idx).setVolume((float)v); saveSynthSongs(ss);}}));
        }
        root.add(songsBox);
        // One left edge for the whole tab: without this, BoxLayout
        // mixes left-aligned labels with centre-aligned rows and
        // headings drift sideways.
        leftAlignAll(root);
        return root;
    }
    void leftAlignAll(Container c){
        for(Component x:c.getComponents()){
            if(x instanceof JComponent jc) jc.setAlignmentX(Component.LEFT_ALIGNMENT);
            if(x instanceof Container cc) leftAlignAll(cc);
        }
    }
    void stepSynthSound(int dir){
        SynthPatch next=SynthBrowser.INSTANCE.neighbor(synthAllSounds(),synthPatch.getName(),dir);
        synthPatch=next.copy(); synthTarget=true; changed();
        status("Synth sound: "+next.getName()+" ("+next.getCategory()+"). Play the keys.");
    }
    /** Browse pop-up: opens on ALL sounds with a clear search every
     *  time, big rows, big Show All / Clear buttons, a plain
     *  "Showing X of Y" count, and a visible scrollbar. Tapping a
     *  sound (or Previous / Next) hears it; only ✓ Use This Sound
     *  keeps it, Close changes nothing. */
    void synthBrowserDialog(Consumer<SynthPatch> onPick){
        List<SynthPatch> all=synthAllSounds();
        // Always start from the whole list: a leftover search or
        // category from last time must never hide sounds.
        synthBrowserCategory="All"; synthBrowserQuery=""; synthBrowserScroll=0;
        JDialog dialog=new JDialog(frame,"Browse All 260+ Sounds ("+all.size()+" sounds)",true);
        JPanel column=vbox(); column.setBorder(new EmptyBorder(14,14,14,14));
        column.add(head("Browse All 260+ Sounds ("+all.size()+" sounds)"));
        JLabel now=lab("Now: "+synthPatch.getName()+" ("+synthPatch.getCategory()+")");
        now.setFont(new Font("SansSerif",Font.BOLD,20));
        column.add(now);
        column.add(lab("Tap a sound to hear it. Drag the scrollbar to jump. ✓ Use This Sound keeps it; Close changes nothing."));
        JTextField search=new JTextField("",24);
        search.setFont(new Font("SansSerif",Font.PLAIN,18));
        search.setPreferredSize(new Dimension(420,48));
        JPanel list=vbox();
        JScrollPane listScroll=new JScrollPane(list);
        listScroll.setVerticalScrollBarPolicy(JScrollPane.VERTICAL_SCROLLBAR_ALWAYS);
        listScroll.getVerticalScrollBar().setPreferredSize(new Dimension(28,0));
        listScroll.getVerticalScrollBar().setUnitIncrement(72);
        listScroll.setPreferredSize(new Dimension(920,520));
        JLabel count=lab("");
        count.setFont(new Font("SansSerif",Font.BOLD,16));
        SynthPatch[] tentative={synthPatch.copy()};
        Runnable[] rebuild=new Runnable[1];
        Runnable[] rebuildChips=new Runnable[1];
        Consumer<SynthPatch> audition=patch->{
            tentative[0]=patch.copy();
            now.setText("Now: "+patch.getName()+" ("+patch.getCategory()+")");
            session.stopSynthPlaybacks();
            session.queueSynthBuffer(DesktopSynth.INSTANCE.renderLiveNote(
                patch,null,60,0.85f,project.getBpm(),0.9),false);
            startAudio();
        };
        rebuild[0]=()->{
            List<SynthPatch> filtered=SynthBrowser.INSTANCE.filter(all,synthBrowserQuery,synthBrowserCategory);
            count.setText("Showing "+filtered.size()+" of "+all.size()+" sounds"
                +(filtered.size()<all.size()
                    ? " — tap Show All Sounds to see everything again" : ""));
            list.removeAll();
            for(SynthPatch patch:filtered){
                boolean isNow=patch.getName().equals(tentative[0].getName());
                JButton row=btn((isNow?"▶ ":"")+patch.getName()+"  —  "+patch.getCategory(),e->{
                    int y=listScroll.getVerticalScrollBar().getValue();
                    audition.accept(patch);
                    rebuild[0].run();
                    SwingUtilities.invokeLater(()->listScroll.getVerticalScrollBar().setValue(y));
                });
                row.setHorizontalAlignment(SwingConstants.LEFT);
                row.setFont(new Font("SansSerif",Font.BOLD,16));
                row.setPreferredSize(new Dimension(860,56));
                if(isNow) row.setBackground(accent);
                list.add(row);
            }
            if(filtered.isEmpty()){
                JLabel none=lab("No sound matches that search.");
                none.setFont(new Font("SansSerif",Font.BOLD,16));
                list.add(none);
                list.add(flow(synthPickBtn("Show All Sounds",e->{
                    synthBrowserCategory="All"; search.setText("");
                    rebuildChips[0].run(); rebuild[0].run();
                })));
            }
            list.revalidate(); list.repaint();
        };
        JPanel chips=new JPanel(new FlowLayout(FlowLayout.LEFT,4,4)); chips.setBackground(bg);
        JScrollPane chipScroll=new JScrollPane(chips,
            JScrollPane.VERTICAL_SCROLLBAR_NEVER,JScrollPane.HORIZONTAL_SCROLLBAR_ALWAYS);
        chipScroll.setPreferredSize(new Dimension(920,72));
        rebuildChips[0]=()->{
            chips.removeAll();
            List<String> cats=new ArrayList<>(); cats.add("All");
            cats.addAll(SynthPresets.INSTANCE.getCATEGORIES()); cats.add("My Sounds");
            for(String cat:cats){
                int n=SynthBrowser.INSTANCE.filter(all,"",cat).size();
                JButton chip=btn(cat+" ("+n+")",e->{
                    synthBrowserCategory=cat; synthBrowserScroll=0;
                    rebuildChips[0].run(); rebuild[0].run();
                    SwingUtilities.invokeLater(()->listScroll.getVerticalScrollBar().setValue(0));
                });
                chip.setFont(new Font("SansSerif",Font.BOLD,15));
                chip.setMargin(new Insets(8,14,8,14));
                chip.setPreferredSize(new Dimension(Math.max(110,chip.getPreferredSize().width),46));
                if(cat.equals(synthBrowserCategory)) chip.setBackground(accent);
                chips.add(chip);
            }
            chips.revalidate(); chips.repaint();
        };
        search.getDocument().addDocumentListener(new javax.swing.event.DocumentListener(){
            public void insertUpdate(javax.swing.event.DocumentEvent e){upd();}
            public void removeUpdate(javax.swing.event.DocumentEvent e){upd();}
            public void changedUpdate(javax.swing.event.DocumentEvent e){upd();}
            void upd(){synthBrowserQuery=search.getText(); synthBrowserScroll=0; rebuild[0].run();}
        });
        column.add(flow(lab("Search by name:"),search,
            synthPickBtn("✕ Clear Search",e->search.setText("")),
            synthPickBtn("Show All Sounds",e->{
                synthBrowserCategory="All"; search.setText("");
                rebuildChips[0].run(); rebuild[0].run();
                SwingUtilities.invokeLater(()->listScroll.getVerticalScrollBar().setValue(0));
            })));
        column.add(lab("Or tap a kind of sound:"));
        column.add(chipScroll);
        column.add(count);
        column.add(listScroll);
        JButton useBtn=synthPickBtn("✓ Use This Sound",e->{session.stopSynthPlaybacks();
            synthBrowserScroll=listScroll.getVerticalScrollBar().getValue();
            dialog.dispose(); onPick.accept(tentative[0].copy());});
        useBtn.setBackground(accent); useBtn.setForeground(Color.WHITE);
        useBtn.setFont(new Font("SansSerif",Font.BOLD,18));
        column.add(flow(
            synthPickBtn("◀ Previous",e->{List<SynthPatch> f=SynthBrowser.INSTANCE.filter(all,synthBrowserQuery,synthBrowserCategory);
                if(!f.isEmpty()){audition.accept(SynthBrowser.INSTANCE.neighbor(f,tentative[0].getName(),-1));
                rebuild[0].run();}}),
            synthPickBtn("Next ▶",e->{List<SynthPatch> f=SynthBrowser.INSTANCE.filter(all,synthBrowserQuery,synthBrowserCategory);
                if(!f.isEmpty()){audition.accept(SynthBrowser.INSTANCE.neighbor(f,tentative[0].getName(),1));
                rebuild[0].run();}}),
            useBtn,
            synthPickBtn("Close — change nothing",e->{session.stopSynthPlaybacks(); dialog.dispose();})));
        rebuildChips[0].run(); rebuild[0].run();
        dialog.setContentPane(scroll(column));
        dialog.setSize(1000,900); dialog.setLocationRelativeTo(frame);
        // Open scrolled to the sound that is playing now, so the
        // highlighted row is right there in the full list.
        int nowIdx=0;
        for(int i=0;i<all.size();i++)
            if(all.get(i).getName().equals(tentative[0].getName())){ nowIdx=i; break; }
        final int openY=Math.max(0,nowIdx*56-112);
        SwingUtilities.invokeLater(()->listScroll.getVerticalScrollBar().setValue(openY));
        dialog.setVisible(true);
    }
    void freezeSynthSong(SynthSong song){
        float[] audio=DesktopSynth.INSTANCE.renderSong(song,project.getBpm());
        String file=song.getName().replaceAll("[^A-Za-z0-9 _-]","")+" synth.wav";
        clipAudio.put(file,audio); saveAudioFile("clips",file,audio,2);
        pushUndo();
        project.getAudioClips().add(new AudioClip(file,song.getName()+" (frozen synth)",0,0.0,0.0,-1.0,1,0.9f,0f,0.0,1.0,false,
            VocalPreset.CLEAN,VocalChain.INSTANCE.paramsFor(VocalPreset.CLEAN),0f,0f,0f,
            audio.length/96000.0,0.0,0.0,false,1.0));
        newSession(); changed(); tabs.setSelectedIndex(TAB_PLAYLIST);
        status("Frozen synth song to a clip on the Playlist: "+song.getName());
    }
    void freezeRow(){
        status("Freezing row "+channel().displayName()+"…");
        new Thread(()->{ try{
            float[] audio=Engine.INSTANCE.renderStemByIndex(project,selRow,vocalAudio,clipAudio,sampleAudio,Map.of());
            String file=channel().displayName().replaceAll("[^A-Za-z0-9 _-]","")+" frozen.wav";
            SwingUtilities.invokeLater(()->{
                clipAudio.put(file,audio); saveAudioFile("clips",file,audio,2); pushUndo();
                project.getAudioClips().add(new AudioClip(file,channel().displayName()+" (frozen)",0,0.0,0.0,-1.0,1,0.9f,0f,0.0,1.0,false,
                    VocalPreset.CLEAN,VocalChain.INSTANCE.paramsFor(VocalPreset.CLEAN),0f,0f,0f,
                    audio.length/96000.0,0.0,0.0,false,1.0));
                newSession(); changed(); tabs.setSelectedIndex(TAB_PLAYLIST);
                status("Row frozen to a clip on the Playlist. The row itself is unchanged.");});
        }catch(Exception e){ SwingUtilities.invokeLater(()->status("Freeze failed: "+e.getMessage())); } }).start();
    }
    void analyzeLoudness(){
        status("Analyzing mix…");
        new Thread(()->{ try{
            float[] a=Engine.INSTANCE.renderProject(project,vocalAudio,clipAudio,sampleAudio,Map.of());
            double pk=0,rms=0; int clipped=0;
            for(float s:a){pk=Math.max(pk,Math.abs(s));rms+=(double)s*s;if(Math.abs(s)>=0.999)clipped++;}
            rms=Math.sqrt(rms/Math.max(1,a.length));
            String msg=String.format("Mix: %.1f seconds, peak %.1f dB, average %.1f dB, clipped samples %d.%s",
                a.length/96000.0,20*Math.log10(Math.max(pk,1e-6)),20*Math.log10(Math.max(rms,1e-6)),
                clipped,clipped>0?" Turn master volume down a little.":" No clipping.");
            SwingUtilities.invokeLater(()->{info(msg); status(msg);});
        }catch(Exception e){ SwingUtilities.invokeLater(()->status("Analyze failed: "+e.getMessage())); } }).start();
    }
    void backupProject(){
        try{
            Path dir=homeDir().resolve("backups"); Files.createDirectories(dir);
            String stamp=new java.text.SimpleDateFormat("yyyyMMdd-HHmmss").format(new java.util.Date());
            String name=project.getName().replaceAll("[^A-Za-z0-9 _-]","")+"-"+stamp+".json";
            Files.writeString(dir.resolve(name),ProjectIO.INSTANCE.save(project));
            status("Project backed up: "+dir.resolve(name));
        }catch(Exception e){ status("Backup failed: "+e.getMessage()); }
    }
    void audioSettingsDialog(){
        JPanel p=vbox(); p.add(head("Audio settings"));
        p.add(lab("Sample rate is 48000 Hz (the whole app renders at 48 kHz, so exports match what you hear)."));
        p.add(lab("Buffer: smaller = keys answer faster and Hear Myself Live hears you sooner, bigger = safer on slow computers. Takes effect next Play / next Hear Myself Live."));
        p.add(flow(lab("Buffer frames:"),
            combo(new String[]{"256 (fastest — Hear Myself)","512 (fast)","1024 (normal)","2048 (safe)","4096 (safest)"},
                audioBufferFrames==256?0:audioBufferFrames==512?1:audioBufferFrames==1024?2:audioBufferFrames==2048?3:4,
                i->{audioBufferFrames=new int[]{256,512,1024,2048,4096}[i];
                    status("Audio buffer "+audioBufferFrames+" frames (about "
                        +Math.round(audioBufferFrames*1000.0/48000)+" ms).");})));
        List<String> devices=new ArrayList<>(); devices.add("System default");
        for(Mixer.Info mi:AudioSystem.getMixerInfo()) devices.add(mi.getName());
        p.add(flow(lab("Output device:"),
            combo(devices.toArray(new String[0]),
                Math.max(0,devices.indexOf(audioDeviceName.isEmpty()?"System default":audioDeviceName)),
                i->{audioDeviceName=i==0?"":devices.get(i);
                    status("Output device: "+devices.get(i)+". Takes effect next Play.");})));
        List<String> inputs=new ArrayList<>(); inputs.add("System default");
        AudioFormat micFmt=new AudioFormat(48000,16,1,true,false);
        for(Mixer.Info mi:AudioSystem.getMixerInfo()){
            try{ Mixer mx=AudioSystem.getMixer(mi);
                if(mx.isLineSupported(new DataLine.Info(TargetDataLine.class,micFmt)))
                    inputs.add(mi.getName());
            }catch(Exception ignored){} }
        p.add(flow(lab("Microphone / input device:"),
            combo(inputs.toArray(new String[0]),
                Math.max(0,inputs.indexOf(audioInputDeviceName.isEmpty()?"System default":audioInputDeviceName)),
                i->{audioInputDeviceName=i==0?"":inputs.get(i);
                    status("Microphone: "+inputs.get(i)+". Takes effect next Record / Hear Myself Live.");})));
        p.add(lab("Hear Myself Live uses this buffer + microphone + output device. About "
            +LiveMonitor.INSTANCE.approxLatencyMs(audioBufferFrames)
            +" ms voice-to-ears at the current buffer (the device adds a little). Headphones best — speakers feed back."));
        p.add(lab("Latency calibration for vocal recording is in Vocals. If sound crackles, pick a bigger buffer."));
        JOptionPane.showMessageDialog(frame,p,"Audio Settings",JOptionPane.PLAIN_MESSAGE);
    }
    void midiDialog(){
        JPanel p=vbox(); p.add(head("MIDI controller"));
        p.add(lab("Plug in a MIDI keyboard, pick it here, and play — notes go to Keys or Synth, whichever the switch chooses. Sustain pedal works."));
        List<javax.sound.midi.MidiDevice.Info> infos=new ArrayList<>();
        List<String> names=new ArrayList<>();
        for(javax.sound.midi.MidiDevice.Info info:javax.sound.midi.MidiSystem.getMidiDeviceInfo()){
            try{ javax.sound.midi.MidiDevice d=javax.sound.midi.MidiSystem.getMidiDevice(info);
                if(d.getMaxTransmitters()!=0){infos.add(info);names.add(info.getName());}
            }catch(Exception ignored){}
        }
        if(names.isEmpty()) p.add(lab("No MIDI input device found. Plug one in and open this again."));
        else p.add(flow(lab("Device:"),combo(names.toArray(new String[0]),0,i->openMidi(infos.get(i)))));
        p.add(flow(btn(midiLearning?"Move a knob now… (learning)":"MIDI Learn: master volume knob",
            e->{midiLearning=true; status("MIDI Learn: move the knob you want for master volume."); refreshAll();}),
            lab(midiLearnCc>=0?("Master volume knob: CC "+midiLearnCc):"No knob learned yet")));
        JOptionPane.showMessageDialog(frame,p,"MIDI Controller",JOptionPane.PLAIN_MESSAGE);
    }
    void openMidi(javax.sound.midi.MidiDevice.Info info){
        try{
            if(midiDevice!=null) midiDevice.close();
            midiDevice=javax.sound.midi.MidiSystem.getMidiDevice(info);
            midiDevice.open();
            midiDevice.getTransmitter().setReceiver(new javax.sound.midi.Receiver(){
                public void send(javax.sound.midi.MidiMessage msg,long ts){
                    if(msg instanceof javax.sound.midi.ShortMessage sm){
                        int cmd=sm.getCommand(), d1=sm.getData1(), d2=sm.getData2();
                        SwingUtilities.invokeLater(()->{
                            if(cmd==javax.sound.midi.ShortMessage.NOTE_ON&&d2>0)
                                noteOn(d1,Math.max(0.05f,d2/127f));
                            else if(cmd==javax.sound.midi.ShortMessage.NOTE_OFF
                                ||(cmd==javax.sound.midi.ShortMessage.NOTE_ON&&d2==0))
                                noteOff(d1);
                            else if(cmd==javax.sound.midi.ShortMessage.CONTROL_CHANGE){
                                if(midiLearning){midiLearnCc=d1;midiLearning=false;
                                    status("MIDI Learn done: CC "+d1+" is master volume.");}
                                else if(d1==midiLearnCc){
                                    project.setMasterVolume(d2/127f*1.2f); autosave();}
                                else if(d1==64){sustainOn=d2>=64;
                                    if(!sustainOn){for(int m:new ArrayList<>(sustained))
                                        session.liveNoteOff(channel().getInstrument(),m);
                                        sustained.clear();}}
                            }
                        });
                    }
                }
                public void close(){}
            });
            status("MIDI controller ready: "+info.getName()+". Play it — Keys|Synth switch chooses the sound.");
        }catch(Exception e){ status("MIDI: "+e.getMessage()); }
    }
}
