package com.abrah.nightmare;
import java.util.*;
final class LabGraph {
 static List<StudioNode> paste(List<StudioNode> base,List<StudioNode> pick){
  if(pick.isEmpty())throw new IllegalArgumentException("Copy some nodes first.");
  if(base.size()+pick.size()>64)throw new IllegalArgumentException("The graph limit is 64 nodes.");
  List<StudioNode> out=new ArrayList<>(base);
  int id=0;float right=0,left=Float.MAX_VALUE;
  for(StudioNode n:base){id=Math.max(id,n.getId());right=Math.max(right,n.getX()+n.getWidth());}
  Map<Integer,Integer> ids=new HashMap<>();
  for(StudioNode n:pick){ids.put(n.getId(),++id);left=Math.min(left,n.getX());}
  for(StudioNode n:pick){
   Map<String,Integer> links=new LinkedHashMap<>();
   for(Map.Entry<String,Integer> link:n.getIns().entrySet())
    if(ids.containsKey(link.getValue()))links.put(link.getKey(),ids.get(link.getValue()));
   out.add(new StudioNode(ids.get(n.getId()),n.getKind(),n.getX()-left+right+48,n.getY(),
    new LinkedHashMap<>(n.getParams()),links,n.getWidth(),n.getExtra(),n.getCollapsed()));
  }
  return out;
 }
 static boolean valid(String key,String value){
  try{
   if(key.equals("cfg")||key.equals("strength")){
    double d=Double.parseDouble(value);
    return key.equals("cfg")?d>=1&&d<=15:d>=-2&&d<=2;
   }
   int i=Integer.parseInt(value);
   return key.equals("seed")?i>=0:i>=1&&i<=(key.equals("steps")?50:5);
  }catch(NumberFormatException ex){return false;}
 }
 static List<String> samplers(List<String> original){
  List<String> list=new ArrayList<>(original);
  list.addAll(Arrays.asList("dpm++2m","dpm++2m_sde","lcm"));return list;
 }
 static List<String> schedules(List<String> original){
  List<String> list=new ArrayList<>(original);
  list.addAll(Arrays.asList("sgm_uniform","bong_tangent","beta","linear_quadratic","beta57","radiance_shift"));return list;
 }
 static String desktop(String id){
  if("dpm++2m".equals(id))return "dpmpp_2m";
  if("dpm++2m_sde".equals(id))return "dpmpp_2m_sde";
  return id;
 }
 static String local(String id){
  if("dpmpp_2m".equals(id))return "dpm++2m";
  if("dpmpp_2m_sde".equals(id))return "dpm++2m_sde";
  return id;
 }
}
