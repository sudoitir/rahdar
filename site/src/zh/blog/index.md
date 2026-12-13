---
layout: doc
title: "博客"
seoTitle: "Rahdar 博客：运行 Kafka、RabbitMQ 与 Artemis 的工程笔记"
description: "关于在生产环境中运行 Apache Kafka、RabbitMQ 和 ActiveMQ Artemis 的工程笔记，来自 Rahdar 的开发者。"
outline: false
---

<script setup>
import { data } from '../../blog/posts.data.ts'
const posts = data.filter((p) => p.locale === 'zh')
</script>

# 博客 {#blog}

这里记录 Rahdar 是怎样构建的、为什么这样设计，以及我们在生产环境中维护 broker 时学到的东西。没有固定的更新节奏，值得一读的时候才发布。可以通过 [Atom 订阅](/zh/blog/feed.xml) 关注更新。

<ol class="blog-list">
  <li v-for="post in posts" :key="post.url">
    <time :datetime="post.date">{{ post.date }}</time>
    <a :href="post.url">{{ post.title }}</a>
    <p>{{ post.description }}</p>
  </li>
</ol>
