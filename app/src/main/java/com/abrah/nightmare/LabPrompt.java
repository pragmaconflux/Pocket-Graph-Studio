package com.abrah.nightmare;
import android.app.*;
import android.widget.*;
import java.util.*;
import static com.abrah.nightmare.Lab.*;
final class LabPrompt {
 static void choose(Lab host,StudioEngine e){
  if(!editable(e))return;
  StudioGraph g=e.getGraph();List<StudioNode> nodes=new ArrayList<>();List<String> titles=new ArrayList<>();
  for(StudioNode n:g.getNodes())if(n.getKind()==StudioType.TEXT){
   nodes.add(n);String text=n.value("text");
   titles.add("#"+n.getId()+"  "+(text.isEmpty()?"Empty text":text.substring(0,Math.min(65,text.length()))));
  }
  if(nodes.isEmpty()){note("Add a text node first.");return;}
  new AlertDialog.Builder(host.getActivity()).setTitle("Edit a text node").setItems(titles.toArray(new String[0]),(d,i)->edit(host,e,g,nodes.get(i))).setNegativeButton("Cancel",null).show();
 }
 static void edit(Lab host,StudioEngine e,StudioGraph g,StudioNode n){
  Activity a=host.getActivity();LinearLayout l=host.column();ScrollView s=new ScrollView(a);s.addView(l);
  host.label(l,"Select a phrase and tap Wrap with weight. Try 1.2 for emphasis or 0.8 to soften. Use standard MOSS with GGUF files. Use decimal weights between 0.10 and 2.00. Avoid nesting and the external INT8 path.");
  EditText input=new EditText(a);input.setText(n.value("text"));input.setMinLines(3);input.setMaxLines(7);l.addView(input);
  TextView value=new TextView(a);value.setText("Weight 1.2");l.addView(value);
  SeekBar b=new SeekBar(a);b.setMin(1);b.setMax(20);b.setProgress(12);b.setOnSeekBarChangeListener(new LabEdit.Change(v->value.setText("Weight "+v/10.0)));l.addView(b);
  for(String mode:new String[]{"Wrap with weight","Move to front"}){
   Button btn=new Button(a);btn.setText(mode);l.addView(btn);btn.setOnClickListener(v->{
    int start=Math.min(input.getSelectionStart(),input.getSelectionEnd()),end=Math.max(input.getSelectionStart(),input.getSelectionEnd());
    if(start<0||start==end){note("Long-press the phrase to select it.");return;}
    String phrase=input.getText().subSequence(start,end).toString();
    if(mode.startsWith("Wrap")){
     String before=input.getText().toString().substring(0,start);
     if(phrase.contains("(")||phrase.contains(")")||before.lastIndexOf('(')>before.lastIndexOf(')')){
      note("Select a phrase outside parentheses. Edit existing numbers directly.");return;
     }
     input.getText().replace(start,end,"("+phrase+":"+b.getProgress()/10.0+")");
    }
    else{input.getText().delete(start,end);input.getText().insert(0,phrase+", ");}
   });
  }
  new AlertDialog.Builder(a).setTitle("Prompt emphasis").setView(s).setNegativeButton("Cancel",null).setPositiveButton("Apply",(dialog,i)->{
   if(!editable(e)||e.getGraph()!=g)return;
   List<StudioNode> out=new ArrayList<>(g.getNodes());Map<String,String> p=new LinkedHashMap<>(n.getParams());
   p.put("text",input.getText().toString());out.set(out.indexOf(n),new StudioNode(n.getId(),n.getKind(),n.getX(),n.getY(),p,n.getIns(),n.getWidth(),n.getExtra(),n.getCollapsed()));
   e.change(new StudioGraph(out),true);
  }).show();
 }
}
