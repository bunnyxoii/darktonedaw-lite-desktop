package com.bunny.darktonedawlite.desktop;
import com.bunny.darktonedawlite.engine.*;
import javax.sound.sampled.*;
import javax.swing.*;
import java.awt.*;
import java.awt.event.*;
import java.io.*;
import java.nio.file.*;
import java.util.*;
import java.util.List;

/** DarkToneDAW Lite desktop (Windows + Linux). Free DAW for goth/industrial/
 *  hellektro/aggrotech/EBM/emo metal. Same music brain + project files as phone. */
public class Main {
    static final String VERSION = "2.3.1";
    Project project = DemoProject.INSTANCE.create();
    RenderSession session;
    volatile boolean playing = false;
    Thread audioThread;
    int selRow = 0, octave = 4;
    boolean recordKeys = false; long recordStartMs = 0;
    final Map<String, FloatArrayBox> vocalAudio = new HashMap<>();
    JFrame frame; JPanel gridPanel, rowsPanel, vocalPanel, keysPanel;
    JLabel status = new JLabel("Ready");
    JComboBox<String> patternBox, gridLenBox, loopBox, vocalPresetBox;
    JSpinner bpmSpin;
    final Map<Character,Integer> keyMap = new HashMap<>();
    final Set<Character> held = new HashSet<>();
    // Bunny mapping: asdfghjkl white keys, qwertyuiop black keys
    static final String WHITE = "asdfghjkl;'";
    static final String BLACK = "qwertyuiop";
    static final int[] WHITE_OFF = {0,2,4,5,7,9,11,12,14,16,17};
    static final int[] BLACK_OFF = {1,3,-1,6,8,10,-1,13,15,-1}; // -1 = no black key there

    static class FloatArrayBox { float[] a; FloatArrayBox(float[] a){this.a=a;} }

    public static void main(String[] args) {
        if (args.length>0 && args[0].equals("--selftest")) { selftest(); return; }
        SwingUtilities.invokeLater(() -> new Main().build());
    }
    static void selftest() {
        Project p = DemoProject.INSTANCE.create();
        float[] audio = Engine.INSTANCE.renderProject(p, Map.of(), Map.of(), Map.of(), Map.of());
        double peak=0; for(float f:audio) peak=Math.max(peak,Math.abs(f));
        String json = ProjectIO.INSTANCE.save(p);
        Project p2 = ProjectIO.INSTANCE.load(json);
        System.out.println("SELFTEST instruments="+InstrumentId.values().length
          +" vocalPresets="+VocalPreset.values().length
          +" renderSamples="+audio.length+" peak="+peak
          +" roundtripPatterns="+p2.getPatterns().size()
          +" midiBytes="+MidiExport.INSTANCE.exportPattern(p,0).length
          +" loops="+Loops.INSTANCE.library().size());
        if (peak<=0.01 || p2.getPatterns().isEmpty()) System.exit(1);
        System.out.println("SELFTEST_OK");
    }

    Pattern pattern(){ return project.getPatterns().get(Math.min(session.getPatternIndex(), project.getPatterns().size()-1)); }
    Map<String,float[]> vocalMap(){ Map<String,float[]> m=new HashMap<>(); vocalAudio.forEach((k,v)->m.put(k,v.a)); return m; }
    void newSession(){ session = new RenderSession(project, vocalMap(), Map.of(), Map.of()); }

    void build() {
        if (project.getVocalTracks().isEmpty()) project.getVocalTracks().add(new VocalTrack(1,"Vocal Track 1",0.9f,0f,false,false,VocalPreset.CLASSIC_HELLEKTRO,VocalChain.INSTANCE.paramsFor(VocalPreset.CLASSIC_HELLEKTRO),0.0,1.0));
        newSession();
        for(int i=0;i<WHITE.length();i++) keyMap.put(WHITE.charAt(i), WHITE_OFF[i]);
        for(int i=0;i<BLACK.length();i++) if(BLACK_OFF[i]>=0) keyMap.put(BLACK.charAt(i), BLACK_OFF[i]);
        frame = new JFrame("DarkToneDAW Lite "+VERSION+" — Free DAW");
        frame.setDefaultCloseOperation(JFrame.EXIT_ON_CLOSE);
        frame.setSize(1280, 820);
        JPanel root = new JPanel(new BorderLayout());
        root.setBackground(new Color(18,14,22));
        root.add(transport(), BorderLayout.NORTH);
        JSplitPane split = new JSplitPane(JSplitPane.HORIZONTAL_SPLIT, leftPanel(), centerPanel());
        split.setDividerLocation(300);
        root.add(split, BorderLayout.CENTER);
        root.add(bottomPanel(), BorderLayout.SOUTH);
        frame.setContentPane(root);
        frame.setJMenuBar(menuBar());
        installKeys();
        refreshAll();
        frame.setVisible(true);
    }
    JMenuBar menuBar(){
        JMenuBar mb=new JMenuBar();
        JMenu file=new JMenu("File");
        file.add(item("Save Project…", e->saveProject()));
        file.add(item("Open Project…", e->openProject()));
        file.add(item("Export WAV…", e->exportWav()));
        file.add(item("Export MIDI…", e->exportMidi()));
        file.add(item("Report a problem (email)", e->reportProblem()));
        mb.add(file);
        JMenu help=new JMenu("Help");
        help.add(item("Keyboard: A S D F G H J K L = white keys, Q W E R T Y U I O P = black keys, Z/X octave", e->{}));
        help.add(item("About / Donate", e->about()));
        mb.add(help);
        return mb;
    }
    JMenuItem item(String t, ActionListener a){ JMenuItem i=new JMenuItem(t); i.addActionListener(a); return i; }
    JButton btn(String t, ActionListener a){ JButton b=new JButton(t); b.addActionListener(a); b.setFocusable(false); return b; }

    JPanel transport(){
        JPanel p=new JPanel(new FlowLayout(FlowLayout.LEFT));
        p.setBackground(new Color(30,20,40));
        p.add(btn("▶ Play Pattern", e->{session.setMode(PlayMode.PATTERN); startAudio();}));
        p.add(btn("▶ Play Song", e->{session.setMode(PlayMode.SONG); startAudio();}));
        p.add(btn("■ Stop", e->stopAudio()));
        p.add(btn("■ Stop Vocals", e->{session.stopVocalPlaybacks(); status.setText("Vocals stopped — music keeps playing");}));
        p.add(new JLabel("BPM")); bpmSpin=new JSpinner(new SpinnerNumberModel(project.getBpm(),30,300,1));
        bpmSpin.addChangeListener(e->{project.setBpm(((Number)bpmSpin.getValue()).doubleValue()); autosave();});
        p.add(bpmSpin);
        patternBox=new JComboBox<>(); patternBox.addActionListener(e->{session.setPatternIndex(Math.max(0,patternBox.getSelectedIndex())); refreshAll();});
        p.add(patternBox);
        p.add(btn("+ Pattern", e->{project.getPatterns().add(new Pattern("Pattern "+(project.getPatterns().size()+1),32,Channel.Companion.defaultChannels()));
            project.getBlocks().add(new Block(project.getPatterns().size()-1, project.songLengthBars())); refreshAll(); autosave();}));
        p.add(new JLabel("Grid")); gridLenBox=new JComboBox<>(new String[]{"16","32","64"});
        gridLenBox.setSelectedItem("32");
        gridLenBox.addActionListener(e->{pattern().setLengthSteps(Integer.parseInt((String)gridLenBox.getSelectedItem())); refreshAll(); autosave();});
        p.add(gridLenBox);
        loopBox=new JComboBox<>(); for(Pattern lp:Loops.INSTANCE.library()) loopBox.addItem(lp.getName());
        p.add(loopBox);
        p.add(btn("Load Loop", e->{Pattern lp=Loops.INSTANCE.library().get(loopBox.getSelectedIndex());
            project.getPatterns().set(session.getPatternIndex(), lp); refreshAll(); autosave();}));
        p.add(status);
        return p;
    }
    JPanel leftPanel(){
        JPanel p=new JPanel(new BorderLayout());
        rowsPanel=new JPanel(); rowsPanel.setLayout(new BoxLayout(rowsPanel,BoxLayout.Y_AXIS));
        p.add(new JScrollPane(rowsPanel), BorderLayout.CENTER);
        JPanel south=new JPanel(new GridLayout(0,1));
        south.add(btn("+ Add Row (109 instruments)", e->addRow()));
        south.add(btn("● Record My Keys into selected row", e->toggleRecordKeys()));
        south.add(btn("Undo Last Take", e->{Channel c=pattern().getChannels().get(selRow);
            if(!c.getNotes().isEmpty()) c.getNotes().remove(c.getNotes().size()-1); refreshAll(); autosave();}));
        p.add(south, BorderLayout.SOUTH);
        return p;
    }
    JPanel centerPanel(){
        JPanel p=new JPanel(new BorderLayout());
        gridPanel=new JPanel(){ protected void paintComponent(Graphics g){ super.paintComponent(g); paintGrid(g);} };
        gridPanel.setBackground(new Color(24,18,32));
        gridPanel.addMouseListener(new MouseAdapter(){ public void mouseClicked(MouseEvent e){ gridClick(e);} });
        p.add(new JScrollPane(gridPanel), BorderLayout.CENTER);
        vocalPanel=new JPanel(new FlowLayout(FlowLayout.LEFT));
        p.add(vocalPanel, BorderLayout.SOUTH);
        return p;
    }
    JPanel bottomPanel(){
        JPanel p=new JPanel(new BorderLayout());
        keysPanel=new JPanel(){ protected void paintComponent(Graphics g){ super.paintComponent(g); paintKeys(g);} };
        keysPanel.setPreferredSize(new Dimension(1200,150));
        keysPanel.addMouseListener(new MouseAdapter(){
            public void mousePressed(MouseEvent e){ int m=keyAt(e.getX(),e.getY(),keysPanel.getWidth(),keysPanel.getHeight()); if(m>=0) noteOn(m); }
            public void mouseReleased(MouseEvent e){ int m=keyAt(e.getX(),e.getY(),keysPanel.getWidth(),keysPanel.getHeight()); if(m>=0) noteOff(m); }
        });
        p.add(keysPanel, BorderLayout.CENTER);
        JPanel south=new JPanel(new FlowLayout(FlowLayout.LEFT));
        south.add(btn("Octave − (Z)", e->{octave=Math.max(1,octave-1); keysPanel.repaint();}));
        south.add(btn("Octave + (X)", e->{octave=Math.min(7,octave+1); keysPanel.repaint();}));
        south.add(new JLabel("White keys: A S D F G H J K L ; '   Black keys: Q W E R T Y U I O P   (labels on keys)"));
        JButton donate=btn("Donate: Cash App $Zoeflapjacks", e->about());
        south.add(donate);
        south.add(new JLabel("You can find me Bunny Xoii on Facebook"));
        p.add(south, BorderLayout.SOUTH);
        return p;
    }
    int baseMidi(){ return 12*(octave+1); } // octave 4 -> C4=60
    int keyAt(int x,int y,int w,int h){
        int whites=WHITE.length(); int kw=w/whites;
        if(y<h*0.55){ // black key zone
            for(int i=0;i<BLACK.length();i++){ if(BLACK_OFF[i]<0) continue;
                // black key sits between white i and i+1 roughly
                int bx=(i+1)*kw-kw/3; if(x>=bx && x<bx+kw*2/3) return baseMidi()+BLACK_OFF[i]; }
        }
        int wi=Math.min(whites-1, Math.max(0,x/kw));
        return baseMidi()+WHITE_OFF[wi];
    }
    void paintKeys(Graphics g){
        int w=keysPanel.getWidth(), h=keysPanel.getHeight(), whites=WHITE.length(), kw=w/whites;
        g.setFont(new Font("SansSerif",Font.BOLD,16));
        for(int i=0;i<whites;i++){
            g.setColor(Color.WHITE); g.fillRect(i*kw,0,kw-2,h);
            g.setColor(Color.BLACK); g.drawRect(i*kw,0,kw-2,h-1);
            String lab=String.valueOf(Character.toUpperCase(WHITE.charAt(i)));
            g.drawString(lab, i*kw+kw/2-5, h-14);
            g.setFont(new Font("SansSerif",Font.PLAIN,11));
            g.drawString(noteName(baseMidi()+WHITE_OFF[i]), i*kw+4, h-34);
            g.setFont(new Font("SansSerif",Font.BOLD,16));
        }
        for(int i=0;i<BLACK.length();i++){ if(BLACK_OFF[i]<0) continue;
            int bx=(i+1)*kw-kw/3;
            g.setColor(Color.BLACK); g.fillRect(bx,0,kw*2/3,(int)(h*0.55));
            g.setColor(Color.WHITE);
            g.drawString(String.valueOf(Character.toUpperCase(BLACK.charAt(i))), bx+kw/3-5, (int)(h*0.55)-10);
        }
    }
    String noteName(int m){ String[] n={"C","C#","D","D#","E","F","F#","G","G#","A","A#","B"}; return n[m%12]+(m/12-1); }
    void paintGrid(Graphics g){
        Pattern pat=pattern(); int steps=pat.getLengthSteps(), rows=pat.getChannels().size();
        int cw=Math.max(18, gridPanel.getWidth()/Math.max(1,steps)), ch=30;
        gridPanel.setPreferredSize(new Dimension(cw*steps, ch*rows+4));
        for(int r=0;r<rows;r++){
            Channel c=pat.getChannels().get(r);
            for(int s=0;s<steps;s++){
                g.setColor(r==selRow? new Color(70,40,90): (s%16<8? new Color(38,28,52):new Color(30,22,44)));
                g.fillRect(s*cw+1,r*ch+1,cw-2,ch-2);
            }
            g.setColor(new Color(255,60,90));
            for(NoteEvent n: c.getNotes()){
                int s=(int)Math.round(n.getStartStep());
                if(s>=0&&s<steps) g.fillRoundRect(s*cw+2,r*ch+4,cw-4,ch-8,6,6);
            }
        }
    }
    void gridClick(MouseEvent e){
        Pattern pat=pattern(); int steps=pat.getLengthSteps();
        int cw=Math.max(18, gridPanel.getWidth()/Math.max(1,steps)), ch=30;
        int s=e.getX()/cw, r=e.getY()/ch;
        if(r<0||r>=pat.getChannels().size()||s<0||s>=steps) return;
        selRow=r; Channel c=pat.getChannels().get(r);
        NoteEvent found=null;
        for(NoteEvent n:c.getNotes()) if(Math.round(n.getStartStep())==s) found=n;
        if(found!=null) c.getNotes().remove(found);
        else { int midi=c.getInstrument().name().contains("KICK")||c.getInstrument().name().contains("SNARE")?36:60;
               c.getNotes().add(new NoteEvent(s,1.0,midi,0.9f,-1.0,0,0.0,0f,-1f,1.0,0f,null)); }
        refreshAll(); autosave();
    }
    void refreshAll(){
        patternBox.removeAllItems();
        for(Pattern p:project.getPatterns()) patternBox.addItem(p.getName());
        patternBox.setSelectedIndex(Math.min(session.getPatternIndex(),project.getPatterns().size()-1));
        rowsPanel.removeAll();
        Pattern pat=pattern();
        for(int i=0;i<pat.getChannels().size();i++){
            final int idx=i; Channel c=pat.getChannels().get(i);
            JPanel row=new JPanel(new FlowLayout(FlowLayout.LEFT));
            row.setBackground(i==selRow? new Color(70,40,90): new Color(36,26,50));
            JButton name=btn(c.displayName(), e->{selRow=idx; refreshAll();});
            row.add(name);
            JSlider vol=new JSlider(0,100,(int)(c.getVolume()*100)); vol.setPreferredSize(new Dimension(80,24));
            vol.addChangeListener(e->{c.setVolume(vol.getValue()/100f); autosave();});
            row.add(new JLabel("Vol")); row.add(vol);
            JToggleButton mute=new JToggleButton("Mute",c.getMute()); mute.setFocusable(false);
            mute.addActionListener(e->{c.setMute(mute.isSelected()); autosave();}); row.add(mute);
            JToggleButton solo=new JToggleButton("Solo",c.getSolo()); solo.setFocusable(false);
            solo.addActionListener(e->{c.setSolo(solo.isSelected()); autosave();}); row.add(solo);
            rowsPanel.add(row);
        }
        rowsPanel.revalidate(); rowsPanel.repaint();
        vocalPanel.removeAll();
        vocalPanel.add(btn("● Record Vocals Alone", e->recordVocal(false)));
        vocalPanel.add(btn("● Record Vocals Over Music", e->recordVocal(true)));
        vocalPanel.add(btn("▶ Play Vocals + Grid", e->{session.setPatternVocals(true); session.setMode(PlayMode.PATTERN); startAudio();}));
        vocalPanel.add(btn("■ Stop Vocals", e->session.stopVocalPlaybacks()));
        vocalPresetBox=new JComboBox<>();
        for(VocalPreset vp:VocalPreset.values()) vocalPresetBox.addItem(vp.getDisplayName());
        vocalPanel.add(vocalPresetBox);
        vocalPanel.add(new JLabel("Pitch")); JSlider pitch=new JSlider(-12,12,0);
        pitch.addChangeListener(e->applyVocal(pitch.getValue(),null)); vocalPanel.add(pitch);
        vocalPanel.add(new JLabel("Tone")); JSlider tone=new JSlider(-100,100,0);
        tone.addChangeListener(e->applyVocal(null,tone.getValue()/100f)); vocalPanel.add(tone);
        for(VocalTrack t:project.getVocalTracks()){
            vocalPanel.add(btn("▶ "+t.getName(), e->{session.setPatternVocalTrackId(t.getId());
                session.setPatternVocals(true); session.setMode(PlayMode.PATTERN); startAudio();}));
        }
        vocalPanel.revalidate(); vocalPanel.repaint();
        if(gridPanel!=null) gridPanel.repaint();
        if(keysPanel!=null) keysPanel.repaint();
    }
    void applyVocal(Integer pitch, Float tone){
        for(VocalTrack t:project.getVocalTracks()){
            if(pitch!=null) t.getParams().setPitchShift(pitch.doubleValue());
            if(tone!=null) t.getParams().setToneEq(tone);
        }
        autosave();
    }
    void addRow(){
        String[] names=Arrays.stream(InstrumentId.values()).map(InstrumentId::getDisplayName).toArray(String[]::new);
        String pick=(String)JOptionPane.showInputDialog(frame,"Instrument","Add Row",JOptionPane.PLAIN_MESSAGE,null,names,names[0]);
        if(pick==null) return;
        for(InstrumentId id:InstrumentId.values()) if(id.getDisplayName().equals(pick)){
            if(pattern().getChannels().size()>=24){ status.setText("24 rows max"); return; }
            Channel nc=Channel.Companion.defaultChannels().get(0).copy(); nc.setInstrument(id); nc.getNotes().clear(); pattern().getChannels().add(nc); selRow=pattern().getChannels().size()-1;
        }
        refreshAll(); autosave();
    }
    void toggleRecordKeys(){
        recordKeys=!recordKeys; recordStartMs=System.currentTimeMillis();
        status.setText(recordKeys? "● Recording keys into row "+(selRow+1)+" — play! (click again to stop)"
                                  : "Record done — chart filled, press Play");
        if(recordKeys && !playing){ session.setMode(PlayMode.PATTERN); startAudio(); }
    }
    void noteOn(int midi){
        Channel c=pattern().getChannels().get(selRow);
        session.liveNoteOn(c.getInstrument(), midi, 0.9f, selRow);
        if(!playing) startAudio();
        if(recordKeys){
            double stepMs=60000.0/project.getBpm()/4.0;
            double step=Math.round((System.currentTimeMillis()-recordStartMs)/stepMs)%pattern().getLengthSteps();
            c.getNotes().add(new NoteEvent(step,1.0,midi,0.9f,-1.0,0,0.0,0f,-1f,1.0,0f,null));
            gridPanel.repaint(); autosave();
        }
    }
    void noteOff(int midi){
        Channel c=pattern().getChannels().get(selRow);
        session.liveNoteOff(c.getInstrument(), midi);
    }
    void installKeys(){
        KeyboardFocusManager.getCurrentKeyboardFocusManager().addKeyEventDispatcher(e->{
            if(e.getID()==KeyEvent.KEY_PRESSED){
                char ch=Character.toLowerCase(e.getKeyChar());
                if(ch=='z'){octave=Math.max(1,octave-1); keysPanel.repaint(); return true;}
                if(ch=='x'){octave=Math.min(7,octave+1); keysPanel.repaint(); return true;}
                if(keyMap.containsKey(ch) && !held.contains(ch)){ held.add(ch); noteOn(baseMidi()+keyMap.get(ch)); return true; }
            } else if(e.getID()==KeyEvent.KEY_RELEASED){
                char ch=Character.toLowerCase(e.getKeyChar());
                if(keyMap.containsKey(ch)){ held.remove(ch); noteOff(baseMidi()+keyMap.get(ch)); return true; }
            }
            return false;
        });
    }
    synchronized void startAudio(){
        if(playing) return; playing=true;
        audioThread=new Thread(()->{
            try{
                AudioFormat fmt=new AudioFormat(48000,16,2,true,false);
                SourceDataLine line=AudioSystem.getSourceDataLine(fmt);
                line.open(fmt,8192); line.start();
                byte[] buf=new byte[1024*4];
                while(playing){
                    float[] block=session.renderBlock(1024);
                    for(int i=0;i<block.length;i++){
                        short s=(short)(Math.max(-1,Math.min(1,block[i]))*32767);
                        buf[i*2]=(byte)(s&0xff); buf[i*2+1]=(byte)(s>>8);
                    }
                    line.write(buf,0,buf.length);
                }
                line.drain(); line.close();
            }catch(Exception ex){ SwingUtilities.invokeLater(()->status.setText("Audio: "+ex.getMessage())); playing=false; }
        },"audio"); audioThread.setDaemon(true); audioThread.start();
    }
    void stopAudio(){ playing=false; session.stopAllNotes(); session.stopVocalPlaybacks(); }
    void recordVocal(boolean overMusic){
        if(overMusic){ session.setMode(PlayMode.PATTERN); startAudio(); } else stopAudio();
        status.setText("● Recording vocals"+(overMusic?" over music":" alone")+" — click OK to stop");
        Thread t=new Thread(()->{
            try{
                AudioFormat fmt=new AudioFormat(48000,16,1,true,false);
                TargetDataLine mic=AudioSystem.getTargetDataLine(fmt); mic.open(fmt); mic.start();
                ByteArrayOutputStream out=new ByteArrayOutputStream();
                byte[] b=new byte[4096];
                long end=System.currentTimeMillis()+120000;
                while(System.currentTimeMillis()<end && status.getText().startsWith("●")){
                    int n=mic.read(b,0,b.length); if(n>0) out.write(b,0,n);
                }
                mic.stop(); mic.close();
                byte[] raw=out.toByteArray(); float[] mono=new float[raw.length/2];
                for(int i=0;i<mono.length;i++) mono[i]=((raw[i*2]&0xff)|(raw[i*2+1]<<8))/32768f;
                String name=JOptionPane.showInputDialog(frame,"Name this vocal take:","Vocal "+(project.getVocalClips().size()+1));
                if(name==null||name.isBlank()) name="Vocal "+(project.getVocalClips().size()+1);
                String file=name.replaceAll("[^A-Za-z0-9 _-]","")+".wav";
                Path dir=Paths.get(System.getProperty("user.home"),"DarkToneDAWLite","vocals");
                Files.createDirectories(dir); writeWav(dir.resolve(file), mono, 1);
                vocalAudio.put(file,new FloatArrayBox(mono));
                VocalPreset preset=VocalPreset.values()[Math.max(0,vocalPresetBox.getSelectedIndex())];
                VocalClip clip=new VocalClip(file,0,preset,0.9f,VocalChain.INSTANCE.paramsFor(preset),1,false,false);
                project.getVocalClips().add(clip);
                newSession(); autosave();
                final String savedName=name; SwingUtilities.invokeLater(()->{status.setText("Saved vocal: "+savedName); refreshAll();});
            }catch(Exception ex){ SwingUtilities.invokeLater(()->status.setText("Mic: "+ex.getMessage())); }
        },"mic"); t.setDaemon(true); t.start();
        JOptionPane.showMessageDialog(frame,"Recording… press OK when done.");
        status.setText("Saving vocal…");
    }
    static void writeWav(Path path, float[] interleaved, int channels) throws IOException {
        int frames=interleaved.length/channels;
        try(DataOutputStream o=new DataOutputStream(new BufferedOutputStream(Files.newOutputStream(path)))){
            o.writeBytes("RIFF"); le32(o,36+frames*channels*2); o.writeBytes("WAVEfmt ");
            le32(o,16); le16(o,1); le16(o,channels); le32(o,48000); le32(o,48000*channels*2);
            le16(o,channels*2); le16(o,16); o.writeBytes("data"); le32(o,frames*channels*2);
            for(float f:interleaved){ short s=(short)(Math.max(-1,Math.min(1,f))*32767); le16(o,s); }
        }
    }
    static void le32(DataOutputStream o,int v)throws IOException{o.write(v&0xff);o.write(v>>8&0xff);o.write(v>>16&0xff);o.write(v>>24&0xff);}
    static void le16(DataOutputStream o,int v)throws IOException{o.write(v&0xff);o.write(v>>8&0xff);}
    File pick(boolean save,String ext){
        JFileChooser fc=new JFileChooser();
        if(save? fc.showSaveDialog(frame)==JFileChooser.APPROVE_OPTION
               : fc.showOpenDialog(frame)==JFileChooser.APPROVE_OPTION) return fc.getSelectedFile();
        return null;
    }
    void saveProject(){ File f=pick(true,"json"); if(f==null)return;
        try{ Files.writeString(f.toPath(), ProjectIO.INSTANCE.save(project)); status.setText("Saved "+f.getName()); }
        catch(Exception e){ status.setText(e.getMessage()); } }
    void openProject(){ File f=pick(false,"json"); if(f==null)return;
        try{ project=ProjectIO.INSTANCE.load(Files.readString(f.toPath()));
             if(project.getVocalTracks().isEmpty()) project.getVocalTracks().add(new VocalTrack(1,"Vocal Track 1",0.9f,0f,false,false,VocalPreset.CLASSIC_HELLEKTRO,VocalChain.INSTANCE.paramsFor(VocalPreset.CLASSIC_HELLEKTRO),0.0,1.0));
             newSession(); bpmSpin.setValue(project.getBpm()); refreshAll(); status.setText("Opened "+f.getName()); }
        catch(Exception e){ status.setText(e.getMessage()); } }
    void exportWav(){ File f=pick(true,"wav"); if(f==null)return;
        new Thread(()->{ try{ float[] a=Engine.INSTANCE.renderProject(project,vocalMap(),Map.of(),Map.of(),Map.of());
            writeWav(f.toPath(),a,2); SwingUtilities.invokeLater(()->status.setText("Exported WAV")); }
            catch(Exception e){ SwingUtilities.invokeLater(()->status.setText(e.getMessage())); } }).start(); }
    void exportMidi(){ File f=pick(true,"mid"); if(f==null)return;
        try{ Files.write(f.toPath(), MidiExport.INSTANCE.exportPattern(project,session.getPatternIndex()));
             status.setText("Exported MIDI"); }catch(Exception e){ status.setText(e.getMessage()); } }
    void autosave(){
        try{ Path dir=Paths.get(System.getProperty("user.home"),"DarkToneDAWLite");
             Files.createDirectories(dir);
             Files.writeString(dir.resolve("autosave.json"), ProjectIO.INSTANCE.save(project)); }catch(Exception ignored){}
    }
    void reportProblem(){
        JOptionPane.showMessageDialog(frame,
          "Email zoeflapjacks@gmail.com\nSubject: DarkToneDAW Lite desktop "+VERSION+" problem report\n"
          +"Say what happened. Nothing is sent automatically — you send it yourself.");
    }
    void about(){
        JOptionPane.showMessageDialog(frame,
          "DarkToneDAW Lite "+VERSION+" — Free DAW for Android, Windows and Linux\n"
          +"109 instruments · 36 vocal presets · offline · no account · no ads\n\n"
          +"Donate: Cash App $Zoeflapjacks\nYou can find me Bunny Xoii on Facebook\n"
          +"Report a problem: zoeflapjacks@gmail.com\nCopyright (c) 2026 Bunny Xii — MIT License");
    }
}
